// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"encoding/pem"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/opencontainers/go-digest"
	spec "github.com/opencontainers/image-spec/specs-go/v1"
	"helm.sh/helm/v4/pkg/registry"
	"helm.sh/helm/v4/pkg/storage/driver"
)

func TestReviewFixesRelease(t *testing.T) {
	s := startMockK8s(t, "v1.34.1-eks-5e0fdde", "1", "34", "")
	var manager atomic.Value
	var denyRead atomic.Bool
	observer := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodPatch && r.URL.Query().Get("dryRun") == "" && strings.Contains(r.Header.Get("Content-Type"), "apply-patch") {
			manager.Store(r.URL.Query().Get("fieldManager"))
		}
		if r.Method == http.MethodGet && strings.HasSuffix(r.URL.Path, "/secrets") && denyRead.CompareAndSwap(true, false) {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		s.serve(w, r)
	}))
	defer observer.Close()
	conn := s.bearerConn()
	conn["serverUrl"] = observer.URL
	conn["caCertificatePem"] = string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: observer.Certificate().Raw}))
	chart := func(v, extra string) map[string]any {
		return map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, v, extra)}
	}
	req := func(name, extra string) map[string]any {
		return map[string]any{
			"connection":               conn,
			"release":                  map[string]any{"namespace": "prod", "name": name},
			"chart":                    chart("1.0.0", extra),
			"disableOpenApiValidation": true,
			"serverSideApply":          true,
		}
	}
	run := func(t *testing.T, op string, r map[string]any) map[string]any {
		t.Helper()
		resp := dispatchJSON(t, op, r)
		if resp["ok"] != true {
			t.Fatalf("%s unexpected error: %v", op, resp["error"])
		}
		return resp["result"].(map[string]any)
	}
	hook := `---
apiVersion: v1
kind: ConfigMap
metadata:
  name: test-hook
  annotations:
    helm.sh/hook: test
`

	t.Run("GuardedInstallClusterCapabilities", func(t *testing.T) {
		r := req("guard", `{{ if contains "eks" .Capabilities.KubeVersion.Version }}
---
apiVersion: v1
kind: ConfigMap
metadata:
  name: extra
{{ end }}
`)
		r["guardrails"] = map[string]any{"maxResources": 2}
		out := dispatchJSON(t, "install", r)
		if out["ok"] == true {
			t.Fatalf("expected POLICY_VIOLATION when live EKS capabilities render 3 resources, got: %v", out["result"])
		}
		errObj := out["error"].(map[string]any)
		if errObj["code"] != "POLICY_VIOLATION" || errObj["mutationOutcome"] != "NOT_ATTEMPTED" {
			t.Fatalf("unexpected error: %v", errObj)
		}
	})

	t.Run("DiagnosticNoValueLeak", func(t *testing.T) {
		r := req("diag", "{{ fail .Values.marker }}\n")
		r["values"] = map[string]any{"values": map[string]any{"marker": "SYNTHETIC_MARKER_123"}}
		r["guardrails"] = map[string]any{"maxResources": 2}
		out := dispatchJSON(t, "install", r)
		if out["ok"] == true {
			t.Fatal("expected template error")
		}
		if strings.Contains(fmt.Sprint(out["error"]), "SYNTHETIC_MARKER_123") {
			t.Fatalf("value marker leaked into returned error: %v", out["error"])
		}
	})

	t.Run("RejectHooksAndDisallowHooks", func(t *testing.T) {
		for _, guard := range []map[string]any{
			{"testHookPolicy": "REJECT"},
			{"disallowHooks": true},
		} {
			r := req("hooks-install", hook)
			r["guardrails"] = guard
			out := dispatchJSON(t, "install", r)
			if out["ok"] == true {
				t.Fatalf("install accepted hook despite %v", guard)
			}
			errObj := out["error"].(map[string]any)
			if errObj["code"] != "POLICY_VIOLATION" || errObj["mutationOutcome"] != "NOT_ATTEMPTED" {
				t.Fatalf("unexpected error for %v: %v", guard, errObj)
			}
		}

		// Invalid testHookPolicy must also be rejected.
		bad := req("hooks-invalid", "")
		bad["guardrails"] = map[string]any{"testHookPolicy": "UNKNOWN_POLICY"}
		out := dispatchJSON(t, "install", bad)
		if out["ok"] == true || out["error"].(map[string]any)["code"] != "POLICY_VIOLATION" {
			t.Fatalf("expected POLICY_VIOLATION for unknown testHookPolicy, got: %v", out)
		}

		// previewInstall must enforce REJECT too.
		prev := map[string]any{
			"mode":       "OFFLINE_RENDER",
			"release":    map[string]any{"namespace": "prod", "name": "hooks-preview"},
			"chart":      chart("1.0.0", hook),
			"guardrails": map[string]any{"testHookPolicy": "REJECT"},
		}
		prevOut := dispatchJSON(t, "previewInstall", prev)
		if prevOut["ok"] == true || prevOut["error"].(map[string]any)["code"] != "POLICY_VIOLATION" {
			t.Fatalf("previewInstall accepted hook despite REJECT: %v", prevOut)
		}
	})

	t.Run("OwnershipEnforcedOnUpgrade", func(t *testing.T) {
		run(t, "install", req("owner", ""))
		s.mu.Lock()
		meta := s.objects["v1/configmaps/prod/owner-cfg"]["metadata"].(map[string]any)
		delete(meta, "labels")
		delete(meta, "annotations")
		s.mu.Unlock()
		r := req("owner", "")
		r["chart"] = chart("2.0.0", "")
		r["serverSideApply"] = "TRUE"
		r["guardrails"] = map[string]any{"requireHelmOwnership": true}
		out := dispatchJSON(t, "upgrade", r)
		s.mu.Lock()
		version := s.objects["v1/configmaps/prod/owner-cfg"]["data"].(map[string]any)["ver"]
		s.mu.Unlock()
		if out["ok"] == true || out["error"].(map[string]any)["code"] != "POLICY_VIOLATION" || version != "1.0.0" {
			t.Fatalf("expected POLICY_VIOLATION preserving version 1.0.0, got ok=%v version=%v err=%v", out["ok"], version, out["error"])
		}

		// Combining requireHelmOwnership with takeOwnership must be rejected.
		r["takeOwnership"] = true
		conflictOut := dispatchJSON(t, "upgrade", r)
		if conflictOut["ok"] == true || conflictOut["error"].(map[string]any)["code"] != "POLICY_VIOLATION" {
			t.Fatalf("expected POLICY_VIOLATION for requireHelmOwnership + takeOwnership, got: %v", conflictOut)
		}
	})

	t.Run("InstallIfMissingOnlyOnNotFound", func(t *testing.T) {
		r := req("absent-denied", "")
		r["serverSideApply"] = "TRUE"
		r["installIfMissing"] = true
		denyRead.Store(true)
		out := dispatchJSON(t, "upgrade", r)
		if denyRead.Load() {
			t.Fatal("fixture did not intercept storage read")
		}
		if out["ok"] == true {
			t.Fatal("installed after 403 on initial release lookup")
		}
		if out["error"].(map[string]any)["code"] != "CLUSTER_FORBIDDEN" {
			t.Fatalf("expected CLUSTER_FORBIDDEN, got: %v", out["error"])
		}

		// When the release genuinely does not exist, installIfMissing must succeed.
		okReq := req("absent-ok", "")
		okReq["serverSideApply"] = "TRUE"
		okReq["installIfMissing"] = true
		okRes := run(t, "upgrade", okReq)
		if int(okRes["release"].(map[string]any)["revision"].(float64)) != 1 {
			t.Fatalf("expected revision 1 for installIfMissing, got: %v", okRes["release"])
		}
	})

	t.Run("NewResourcePlanStableAndStaleOnCreate", func(t *testing.T) {
		run(t, "install", req("plan", ""))
		p := req("plan", "")
		delete(p, "serverSideApply")
		p["chart"] = chart("2.0.0", "---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: planned-new\n")
		a := run(t, "previewServerSideUpgrade", p)
		b := run(t, "previewServerSideUpgrade", p)
		if a["planSha256"] != b["planSha256"] {
			t.Fatalf("two previews with an absent object gave different plan digests: %v vs %v", a["planSha256"], b["planSha256"])
		}
		foundCreate := false
		for _, item := range a["resources"].([]any) {
			m := item.(map[string]any)
			if m["name"] == "planned-new" {
				foundCreate = true
				if m["action"] != "CREATE" {
					t.Fatalf("expected CREATE action for absent object, got: %v", m)
				}
			}
		}
		if !foundCreate {
			t.Fatalf("expected planned-new in preview resources: %v", a["resources"])
		}

		// Simulate another actor recreating the object with Helm ownership metadata before
		// upgradeServerSide runs -> our CREATE->UPDATE pin MUST reject with PLAN_STALE!
		s.mu.Lock()
		s.objects["v1/configmaps/prod/planned-new"] = map[string]any{
			"apiVersion": "v1",
			"kind":       "ConfigMap",
			"metadata": map[string]any{
				"name":            "planned-new",
				"namespace":       "prod",
				"uid":             "external-uid-1",
				"generation":      int64(1),
				"resourceVersion": s.nextRV(),
				"labels":          map[string]any{"app.kubernetes.io/managed-by": "Helm"},
				"annotations": map[string]any{
					"meta.helm.sh/release-name":      "plan",
					"meta.helm.sh/release-namespace": "prod",
				},
			},
			"data": map[string]any{"k": "v"},
		}
		s.mu.Unlock()
		stale := dispatchJSON(t, "upgradeServerSide", map[string]any{
			"preview":            p,
			"expectedPlanSha256": a["planSha256"],
		})
		if stale["ok"] == true || stale["error"].(map[string]any)["code"] != "PLAN_STALE" {
			t.Fatalf("expected PLAN_STALE after concurrent object creation, got: %v", stale)
		}
	})

	t.Run("SSAFieldManagerAndHookDigest", func(t *testing.T) {
		run(t, "install", req("shop", ""))
		p := req("shop", "")
		delete(p, "serverSideApply")
		p["fieldManager"] = "my-platform"
		p["chart"] = chart("2.0.0", "")
		original := p["chart"]
		a := run(t, "previewServerSideUpgrade", p)
		p["chart"] = chart("2.0.0", hook)
		b := run(t, "previewServerSideUpgrade", p)
		if a["planSha256"] == b["planSha256"] {
			t.Fatal("adding hook changed chart/hooks but preserved SSA planSha256")
		}
		p["chart"] = original
		manager.Store("")
		result := run(t, "upgradeServerSide", map[string]any{"preview": p, "expectedPlanSha256": a["planSha256"]})
		if result["fieldManager"] != "my-platform" || manager.Load() != "my-platform" {
			t.Fatalf("fieldManager mismatch: receipt=%v persistentPATCH=%v", result["fieldManager"], manager.Load())
		}

		// ForceConflicts change must also invalidate planSha256.
		pForce := req("shop", "")
		delete(pForce, "serverSideApply")
		pForce["fieldManager"] = "my-platform"
		pForce["chart"] = chart("2.0.0", "")
		pForce["forceConflicts"] = true
		c := run(t, "previewServerSideUpgrade", pForce)
		if a["planSha256"] == c["planSha256"] {
			t.Fatal("changing forceConflicts preserved SSA planSha256")
		}
	})
}

func TestReviewFixesOCITagReadDeniedAndMetadataLimit(t *testing.T) {
	var writes atomic.Int32
	reg := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodHead {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		if r.Method == http.MethodPost || r.Method == http.MethodPut {
			writes.Add(1)
		}
		switch {
		case r.Method == http.MethodPost:
			w.Header().Set("Location", "/v2/org/webapp/blobs/uploads/abc")
			w.WriteHeader(http.StatusAccepted)
		case r.Method == http.MethodPut:
			w.WriteHeader(http.StatusCreated)
		default:
			http.NotFound(w, r)
		}
	}))
	defer reg.Close()
	conn := map[string]any{"registryUrl": reg.URL, "repository": "org/webapp", "allowInsecureHttp": true}
	for op, req := range map[string]map[string]any{
		"pushOciChart":    {"connection": conn, "chart": map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, "1.0.0", "")}, "allowTagOverwrite": false},
		"pushOciArtifact": {"connection": conn, "tag": "stable", "artifactType": "application/json", "payloadBase64": "e30=", "allowTagOverwrite": false},
	} {
		writes.Store(0)
		result := dispatchJSON(t, op, req)
		if result["ok"] == true || writes.Load() != 0 {
			t.Errorf("%s: after HEAD 403, writes=%d, success=%v", op, writes.Load(), result["ok"])
		}
		errObj := result["error"].(map[string]any)
		if errObj["code"] != "REGISTRY_UNAUTHORIZED" || errObj["mutationOutcome"] != "NOT_ATTEMPTED" {
			t.Errorf("%s: unexpected error envelope: %v", op, errObj)
		}
	}

	// Oversized config blob declared in OCI chart manifest must be rejected with INPUT_LIMIT.
	bigCfg := bytes.Repeat([]byte("a"), ociMetadataMaxBytes+10)
	bigCfgDigest := digest.FromBytes(bigCfg)
	manifestJSON := fmt.Sprintf(
		`{"schemaVersion":2,"mediaType":%q,"config":{"mediaType":%q,"digest":%q,"size":%d},"layers":[{"mediaType":%q,"digest":"sha256:0000000000000000000000000000000000000000000000000000000000000000","size":10}]}`,
		spec.MediaTypeImageManifest,
		registry.ConfigMediaType,
		bigCfgDigest.String(),
		len(bigCfg),
		registry.ChartLayerMediaType,
	)
	manifestBytes := []byte(manifestJSON)
	manifestDigest := digest.FromBytes(manifestBytes)
	bigReg := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.Method == http.MethodHead && strings.HasSuffix(r.URL.Path, "/manifests/1.0.0"):
			w.Header().Set("Content-Type", spec.MediaTypeImageManifest)
			w.Header().Set("Docker-Content-Digest", manifestDigest.String())
			w.Header().Set("Content-Length", fmt.Sprint(len(manifestBytes)))
			w.WriteHeader(http.StatusOK)
		case r.Method == http.MethodGet && strings.HasSuffix(r.URL.Path, "/manifests/1.0.0"):
			w.Header().Set("Content-Type", spec.MediaTypeImageManifest)
			w.Header().Set("Docker-Content-Digest", manifestDigest.String())
			_, _ = w.Write(manifestBytes)
		case strings.Contains(r.URL.Path, "/blobs/"):
			t.Errorf("unexpected blob fetch for oversized config metadata: %s", r.URL.Path)
			w.WriteHeader(http.StatusInternalServerError)
		default:
			http.NotFound(w, r)
		}
	}))
	defer bigReg.Close()
	bigRes := dispatchJSON(t, "resolveOciChart", map[string]any{
		"connection": map[string]any{"registryUrl": bigReg.URL, "repository": "org/webapp", "allowInsecureHttp": true},
		"selector":   map[string]any{"kind": "TAG", "value": "1.0.0"},
	})
	if bigRes["ok"] == true || bigRes["error"].(map[string]any)["code"] != "INPUT_LIMIT" {
		t.Fatalf("expected INPUT_LIMIT for oversized OCI config metadata, got: %v", bigRes)
	}
}

func TestReviewFixesPreRegisteredCancel(t *testing.T) {
	// Calling Cancel before Dispatch registers callId returns false (matching C ABI contract)
	// and must still cancel the subsequent Dispatch immediately upon entry.
	const callID = uint64(987654321)
	if Cancel(callID) {
		t.Fatal("expected Cancel before Dispatch to return false")
	}
	s := startMockK8s(t, "v1.35.0", "1", "35", "")
	res := Dispatch([]byte(fmt.Sprintf(
		`{"operation":"clusterCapabilities","callId":%d,"request":{"connection":{"serverUrl":%q,"authType":"BEARER_TOKEN","bearerToken":"tok","caCertificatePem":%q}}}`,
		callID, s.bearerConn()["serverUrl"], s.bearerConn()["caCertificatePem"],
	)))
	if !strings.Contains(string(res), `"CANCELLED"`) {
		t.Fatalf("expected immediate CANCELLED from pre-registered cancel, got: %s", string(res))
	}
}

func TestReviewFixesSQLCacheFailClosed(t *testing.T) {
	sqlDriverCacheMu.Lock()
	origCache := sqlDriverCache
	origPending := sqlDriverPending
	fake := map[string]*driver.SQL{}
	for i := range maxSQLDriverCacheSize {
		fake[fmt.Sprintf("k-%d", i)] = nil
	}
	sqlDriverCache = fake
	sqlDriverPending = map[string]*sqlDriverCall{}
	sqlDriverCacheMu.Unlock()
	defer func() {
		sqlDriverCacheMu.Lock()
		sqlDriverCache = origCache
		sqlDriverPending = origPending
		sqlDriverCacheMu.Unlock()
	}()

	if _, err := getOrOpenSQLDriver("postgres://example.invalid/db", "ns-overflow"); err != errSQLDriverCacheFull {
		t.Fatalf("expected errSQLDriverCacheFull when cache is full, got: %v", err)
	}
}

func TestReviewFixesLookupDriftAndExpiredCancel(t *testing.T) {
	for _, op := range []string{"install", "upgrade", "upgradeServerSide"} {
		t.Run("LookupDrift_"+op, func(t *testing.T) {
			s := startMockK8s(t, "v1.35.0", "1", "35", "")
			var hits atomic.Int32
			var writes atomic.Int32
			limit := int32(1)
			if op == "upgradeServerSide" {
				limit = 2
			}
			srv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if r.Method == http.MethodGet && strings.HasSuffix(r.URL.Path, "/configmaps/render-switch") {
					enabled := hits.Add(1) > limit
					writeJSON(w, http.StatusOK, map[string]any{
						"apiVersion": "v1",
						"kind":       "ConfigMap",
						"metadata":   map[string]any{"name": "render-switch", "namespace": "prod"},
						"data":       map[string]any{"enabled": fmt.Sprint(enabled)},
					})
					return
				}
				if r.Method != http.MethodGet && r.Method != http.MethodHead && r.URL.Query().Get("dryRun") == "" {
					writes.Add(1)
				}
				s.serve(w, r)
			}))
			defer srv.Close()
			conn := s.bearerConn()
			conn["serverUrl"] = srv.URL
			conn["caCertificatePem"] = string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: srv.Certificate().Raw}))
			req := map[string]any{
				"connection":               conn,
				"release":                  map[string]any{"name": "demo", "namespace": "prod"},
				"disableOpenApiValidation": true,
			}
			if op != "install" {
				req["chart"] = map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, "1.0.0", "")}
				req["serverSideApply"] = true
				if out := dispatchJSON(t, "install", req); out["ok"] != true {
					t.Fatal(out["error"])
				}
				delete(req, "serverSideApply")
			}
			writes.Store(0)
			extra := `{{ if eq (lookup "v1" "ConfigMap" "prod" "render-switch").data.enabled "true" }}
---
apiVersion: v1
kind: ConfigMap
metadata:
  name: late-extra
{{ end }}
`
			req["chart"] = map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, "2.0.0", extra)}
			wantCode := "POLICY_VIOLATION"
			if op == "upgradeServerSide" {
				prev := dispatchJSON(t, "previewServerSideUpgrade", req)
				if prev["ok"] != true {
					t.Fatal(prev["error"])
				}
				p := prev["result"].(map[string]any)
				req = map[string]any{"preview": req, "expectedPlanSha256": p["planSha256"]}
				wantCode = "PLAN_STALE"
			} else {
				req["guardrails"] = map[string]any{"maxResources": 2}
			}
			out := dispatchJSON(t, op, req)
			s.mu.Lock()
			_, persisted := s.objects["v1/configmaps/prod/late-extra"]
			s.mu.Unlock()
			if out["ok"] == true || persisted || writes.Load() != 0 {
				t.Fatalf("%s: expected rejection with zero writes and no late-extra; ok=%v writes=%d persisted=%v err=%v", op, out["ok"], writes.Load(), persisted, out["error"])
			}
			errObj := out["error"].(map[string]any)
			if errObj["code"] != wantCode || errObj["mutationOutcome"] != "NOT_ATTEMPTED" {
				t.Fatalf("%s: expected %s/NOT_ATTEMPTED, got: %v", op, wantCode, errObj)
			}
		})
	}

	t.Run("ExpiredPendingCancelIgnored", func(t *testing.T) {
		const id = uint64(412871)
		s := startMockK8s(t, "v1.35.0", "1", "35", "")
		Cancel(id)
		callMu.Lock()
		pendingCancels[id] = time.Now().Add(-pendingCancelTTL - time.Second)
		callMu.Unlock()
		res := Dispatch([]byte(fmt.Sprintf(
			`{"operation":"clusterCapabilities","callId":%d,"request":{"connection":{"serverUrl":%q,"authType":"BEARER_TOKEN","bearerToken":%q,"caCertificatePem":%q}}}`,
			id, s.url(), s.token, s.caPEM,
		)))
		if strings.Contains(string(res), `"CANCELLED"`) || !strings.Contains(string(res), `"ok":true`) {
			t.Fatalf("expected ok:true after expired pending cancel, got: %s", string(res))
		}
	})
}

func TestReviewFixesConcurrentFieldManagers(t *testing.T) {
	for _, mgr := range []string{"helm", "review-a", "review-b"} {
		t.Run(mgr, func(t *testing.T) {
			t.Parallel()
			s := startMockK8s(t, "v1.35.0", "1", "35", "")
			var observing atomic.Bool
			var dry, live atomic.Int32
			srv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if observing.Load() && r.Method == http.MethodPatch && strings.Contains(r.Header.Get("Content-Type"), "apply-patch") {
					if r.URL.Query().Get("dryRun") == "All" {
						dry.Add(1)
					} else {
						live.Add(1)
					}
					if got := r.URL.Query().Get("fieldManager"); got != mgr {
						t.Errorf("manager=%q want %q", got, mgr)
					}
				}
				s.serve(w, r)
			}))
			defer srv.Close()
			conn := s.bearerConn()
			conn["serverUrl"] = srv.URL
			conn["caCertificatePem"] = string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: srv.Certificate().Raw}))
			req := map[string]any{
				"connection":               conn,
				"release":                  map[string]any{"name": "demo", "namespace": "prod"},
				"disableOpenApiValidation": true,
				"serverSideApply":          true,
				"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, "1.0.0", "")},
			}
			if out := dispatchJSON(t, "install", req); out["ok"] != true {
				t.Fatal(out["error"])
			}
			delete(req, "serverSideApply")
			if mgr != "helm" {
				req["fieldManager"] = mgr
			}
			req["chart"] = map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, "2.0.0", "")}
			observing.Store(true)
			prev := dispatchJSON(t, "previewServerSideUpgrade", req)
			if prev["ok"] != true {
				t.Fatal(prev["error"])
			}
			planSHA := prev["result"].(map[string]any)["planSha256"]
			out := dispatchJSON(t, "upgradeServerSide", map[string]any{"preview": req, "expectedPlanSha256": planSHA})
			if out["ok"] != true {
				t.Fatal(out["error"])
			}
			if out["result"].(map[string]any)["fieldManager"] != mgr || dry.Load() == 0 || live.Load() == 0 {
				t.Fatalf("missing PATCH or incorrect receipt: ok=%v dry=%d live=%d mgr=%v", out["ok"], dry.Load(), live.Load(), out["result"].(map[string]any)["fieldManager"])
			}
		})
	}
}

func TestReviewFixesWriteOrderAndInitialResourceSet(t *testing.T) {
	for _, mode := range []string{"install", "upgrade", "upgradeServerSide", "replace"} {
		t.Run("WriteOrder_"+mode, func(t *testing.T) {
			s := startMockK8s(t, "v1.35.0", "1", "35", "")
			var hits, writes, nsWrites atomic.Int32
			limit := int32(1)
			if mode == "upgradeServerSide" {
				limit = 2
			}
			srv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if r.Method == http.MethodGet && r.URL.Path == "/openapi/v3" {
					writeJSON(w, http.StatusOK, map[string]any{"paths": map[string]any{"api/v1": map[string]any{"serverRelativeURL": "/openapi/v3/api/v1"}}})
					return
				}
				if r.Method == http.MethodGet && r.URL.Path == "/openapi/v3/api/v1" {
					patch := map[string]any{"x-kubernetes-group-version-kind": map[string]string{"group": "", "kind": "Namespace", "version": "v1"}, "parameters": []any{map[string]string{"name": "fieldValidation", "in": "query"}}}
					writeJSON(w, http.StatusOK, map[string]any{"openapi": "3.0.0", "paths": map[string]any{"/api/v1/namespaces/{name}": map[string]any{"patch": patch}}})
					return
				}
				if mode == "install" && r.Method == http.MethodGet && r.URL.Path == "/api/v1/namespaces/prod" && nsWrites.Load() == 0 {
					writeJSON(w, http.StatusNotFound, map[string]any{"apiVersion": "v1", "kind": "Status", "status": "Failure", "reason": "NotFound", "code": 404})
					return
				}
				if r.Method == http.MethodGet && strings.HasSuffix(r.URL.Path, "/configmaps/render-switch") {
					enabled := hits.Add(1) > limit
					writeJSON(w, http.StatusOK, map[string]any{
						"apiVersion": "v1",
						"kind":       "ConfigMap",
						"metadata":   map[string]any{"name": "render-switch", "namespace": "settings"},
						"data":       map[string]any{"enabled": fmt.Sprint(enabled)},
					})
					return
				}
				if r.Method != http.MethodGet && r.Method != http.MethodHead && r.URL.Query().Get("dryRun") == "" {
					writes.Add(1)
					if r.URL.Path == "/api/v1/namespaces" || r.URL.Path == "/api/v1/namespaces/prod" {
						nsWrites.Add(1)
						writeJSON(w, http.StatusCreated, map[string]any{"apiVersion": "v1", "kind": "Namespace", "metadata": map[string]any{"name": "prod", "uid": "test-uid"}})
						return
					}
				}
				s.serve(w, r)
			}))
			defer srv.Close()
			conn := s.bearerConn()
			conn["serverUrl"] = srv.URL
			conn["caCertificatePem"] = string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: srv.Certificate().Raw}))
			ref := map[string]any{"name": "demo", "namespace": "prod"}
			req := map[string]any{"connection": conn, "release": ref, "disableOpenApiValidation": true}
			chart := func(ver, extra string) map[string]any {
				return map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, ver, extra)}
			}
			must := func(op string, r map[string]any) any {
				t.Helper()
				out := dispatchJSON(t, op, r)
				if out["ok"] != true {
					t.Fatalf("%s setup: %v", op, out["error"])
				}
				return out["result"]
			}
			op := mode
			switch mode {
			case "install":
				req["createNamespace"] = true
				req["serverSideApply"] = false
			case "replace":
				req["chart"] = chart("1.0.0", "")
				must("install", req)
				must("uninstall", map[string]any{"connection": conn, "release": ref, "keepHistory": true})
				req["replace"] = true
				op = "install"
			default:
				req["chart"] = chart("1.0.0", "")
				req["serverSideApply"] = true
				must("install", req)
				delete(req, "serverSideApply")
				req["chart"] = chart("2.0.0", "")
				must("upgrade", req)
			}
			countHistory := func() int {
				s.mu.Lock()
				defer s.mu.Unlock()
				n := 0
				for key := range s.objects {
					if strings.HasPrefix(key, "v1/secrets/prod/sh.helm.release.v1.demo.v") {
						n++
					}
				}
				return n
			}
			before := countHistory()
			writes.Store(0)
			extra := `{{ if eq (lookup "v1" "ConfigMap" "settings" "render-switch").data.enabled "true" }}
---
apiVersion: v1
kind: ConfigMap
metadata:
  name: late-extra
{{ end }}
`
			req["chart"] = chart("3.0.0", extra)
			want := "POLICY_VIOLATION"
			if op == "upgradeServerSide" {
				prev := must("previewServerSideUpgrade", req).(map[string]any)
				req = map[string]any{"preview": req, "expectedPlanSha256": prev["planSha256"], "maxHistory": 2}
				want = "PLAN_STALE"
			} else {
				req["guardrails"] = map[string]any{"maxResources": 2}
				if op == "upgrade" {
					req["maxHistory"] = 2
				}
			}
			out := dispatchJSON(t, op, req)
			after := countHistory()
			if out["ok"] == true {
				t.Fatalf("%s: expected rejection, got ok", mode)
			}
			e := out["error"].(map[string]any)
			if e["code"] != want || e["mutationOutcome"] != "NOT_ATTEMPTED" || before != after || writes.Load() != 0 || nsWrites.Load() != 0 {
				t.Fatalf("%s: expected %s/NOT_ATTEMPTED with zero writes and history %d->%d; got code=%v outcome=%v writes=%d nsWrites=%d", mode, want, before, after, e["code"], e["mutationOutcome"], writes.Load(), nsWrites.Load())
			}
		})
	}

	t.Run("MaxHistoryTrimStillWorksOnSuccessfulGuardedUpgrade", func(t *testing.T) {
		s := startMockK8s(t, "v1.35.0", "1", "35", "")
		conn := s.bearerConn()
		ref := map[string]any{"name": "hist", "namespace": "prod"}
		for _, v := range []string{"1.0.0", "2.0.0", "3.0.0"} {
			op := "upgrade"
			if v == "1.0.0" {
				op = "install"
			}
			req := map[string]any{
				"connection":               conn,
				"release":                  ref,
				"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, v, "")},
				"disableOpenApiValidation": true,
				"guardrails":               map[string]any{"maxResources": 5},
			}
			if op == "upgrade" {
				req["maxHistory"] = 2
			}
			if out := dispatchJSON(t, op, req); out["ok"] != true {
				t.Fatalf("%s v%s failed: %v", op, v, out["error"])
			}
		}
		s.mu.Lock()
		n := 0
		for key := range s.objects {
			if strings.HasPrefix(key, "v1/secrets/prod/sh.helm.release.v1.hist.v") {
				n++
			}
		}
		s.mu.Unlock()
		if n != 2 {
			t.Fatalf("expected maxHistory=2 to retain 2 revisions after successful guarded upgrade, got %d", n)
		}
	})

	for _, op := range []string{"install", "upgrade"} {
		t.Run("InitialSameResourceSetAllowed_"+op, func(t *testing.T) {
			s := startMockK8s(t, "v1.35.0", "1", "35", "")
			req := map[string]any{
				"connection":               s.bearerConn(),
				"release":                  map[string]any{"name": "demo", "namespace": "prod"},
				"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, "1.0.0", "")},
				"disableOpenApiValidation": true,
				"guardrails":               map[string]any{"requireSameResourceSet": true},
			}
			if op == "upgrade" {
				req["installIfMissing"] = true
			}
			if out := dispatchJSON(t, op, req); out["ok"] != true {
				t.Fatalf("first install cannot compare with a prior revision: %v", out["error"])
			}
		})
	}
}

func TestReviewFixesHookWriteOrderAndRendererScope(t *testing.T) {
	for _, strategy := range []string{"COMBINED", "SEPARATE", "NO_HOOKS"} {
		for _, mode := range []string{"install", "replace"} {
			t.Run("HookWriteOrder_"+strategy+"_"+mode, func(t *testing.T) {
				s := startMockK8s(t, "v1.35.0", "1", "35", "")
				var hits, writes, nsWrites atomic.Int32
				srv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
					if r.Method == http.MethodGet && r.URL.Path == "/openapi/v3" {
						writeJSON(w, http.StatusOK, map[string]any{"paths": map[string]any{"api/v1": map[string]any{"serverRelativeURL": "/openapi/v3/api/v1"}}})
						return
					}
					if r.Method == http.MethodGet && r.URL.Path == "/openapi/v3/api/v1" {
						patch := map[string]any{"x-kubernetes-group-version-kind": map[string]string{"group": "", "kind": "Namespace", "version": "v1"}, "parameters": []any{map[string]string{"name": "fieldValidation", "in": "query"}}}
						writeJSON(w, http.StatusOK, map[string]any{"openapi": "3.0.0", "paths": map[string]any{"/api/v1/namespaces/{name}": map[string]any{"patch": patch}}})
						return
					}
					if mode == "install" && r.Method == http.MethodGet && r.URL.Path == "/api/v1/namespaces/prod" && nsWrites.Load() == 0 {
						writeJSON(w, http.StatusNotFound, map[string]any{"apiVersion": "v1", "kind": "Status", "status": "Failure", "reason": "NotFound", "code": 404})
						return
					}
					if r.Method == http.MethodGet && strings.HasSuffix(r.URL.Path, "/configmaps/render-switch") {
						enabled := hits.Add(1) > 1
						writeJSON(w, http.StatusOK, map[string]any{
							"apiVersion": "v1",
							"kind":       "ConfigMap",
							"metadata":   map[string]any{"name": "render-switch", "namespace": "settings"},
							"data":       map[string]any{"enabled": fmt.Sprint(enabled)},
						})
						return
					}
					if r.Method != http.MethodGet && r.Method != http.MethodHead && r.URL.Query().Get("dryRun") == "" {
						writes.Add(1)
						if r.URL.Path == "/api/v1/namespaces" || r.URL.Path == "/api/v1/namespaces/prod" {
							nsWrites.Add(1)
							writeJSON(w, http.StatusCreated, map[string]any{"apiVersion": "v1", "kind": "Namespace", "metadata": map[string]any{"name": "prod", "uid": "test-uid"}})
							return
						}
					}
					s.serve(w, r)
				}))
				defer srv.Close()
				conn := s.bearerConn()
				conn["serverUrl"] = srv.URL
				conn["caCertificatePem"] = string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: srv.Certificate().Raw}))
				ref := map[string]any{"name": "demo", "namespace": "prod"}
				req := map[string]any{"connection": conn, "release": ref, "disableOpenApiValidation": true}
				chart := func(ver, extra string) map[string]any {
					return map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, ver, extra)}
				}
				if mode == "install" {
					req["createNamespace"] = true
					req["serverSideApply"] = false
				} else {
					req["chart"] = chart("1.0.0", "")
					if out := dispatchJSON(t, "install", req); out["ok"] != true {
						t.Fatalf("install setup: %v", out["error"])
					}
					if out := dispatchJSON(t, "uninstall", map[string]any{"connection": conn, "release": ref, "keepHistory": true}); out["ok"] != true {
						t.Fatalf("uninstall setup: %v", out["error"])
					}
					req["replace"] = true
				}
				countHistory := func() int {
					s.mu.Lock()
					defer s.mu.Unlock()
					n := 0
					for key := range s.objects {
						if strings.HasPrefix(key, "v1/secrets/prod/sh.helm.release.v1.demo.v") {
							n++
						}
					}
					return n
				}
				before := countHistory()
				writes.Store(0)
				extra := `{{ if eq (lookup "v1" "ConfigMap" "settings" "render-switch").data.enabled "true" }}
---
apiVersion: v1
kind: ConfigMap
metadata:
  name: late-hook
  annotations:
    helm.sh/hook: test
{{ end }}
`
				req["chart"] = chart("2.0.0", extra)
				req["postRenderer"] = map[string]any{"strategy": strategy, "addLabels": map[string]string{"review": "true"}}
				req["guardrails"] = map[string]any{"disallowHooks": true}
				out := dispatchJSON(t, "install", req)
				after := countHistory()
				if out["ok"] == true {
					t.Fatalf("%s/%s: expected rejection for late hook", strategy, mode)
				}
				e := out["error"].(map[string]any)
				if e["code"] != "POLICY_VIOLATION" || e["mutationOutcome"] != "NOT_ATTEMPTED" || before != after || writes.Load() != 0 || nsWrites.Load() != 0 {
					t.Fatalf("%s/%s: expected POLICY_VIOLATION/NOT_ATTEMPTED with zero writes and history %d->%d; got code=%v outcome=%v writes=%d nsWrites=%d", strategy, mode, before, after, e["code"], e["mutationOutcome"], writes.Load(), nsWrites.Load())
				}
			})
		}

		t.Run("HookRendererScope_"+strategy, func(t *testing.T) {
			s := startMockK8s(t, "v1.35.0", "1", "35", "")
			conn := s.bearerConn()
			ref := map[string]any{"name": "demo", "namespace": "prod"}
			extra := `---
apiVersion: v1
kind: ConfigMap
metadata:
  name: stable-hook
  annotations:
    helm.sh/hook: test
`
			req := map[string]any{
				"connection":               conn,
				"release":                  ref,
				"disableOpenApiValidation": true,
				"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": buildInMemoryChart(t, "1.0.0", extra)},
				"guardrails":               map[string]any{"testHookPolicy": "ALLOW"},
				"postRenderer":             map[string]any{"strategy": strategy, "addLabels": map[string]string{"scope-check": "included"}},
			}
			if out := dispatchJSON(t, "install", req); out["ok"] != true {
				t.Fatal(out["error"])
			}
			read := func(section string) map[string]any {
				t.Helper()
				res := dispatchJSON(t, "getReleaseContent", map[string]any{"connection": conn, "release": ref, "section": section})
				if res["ok"] != true {
					t.Fatal(res["error"])
				}
				return res["result"].(map[string]any)
			}
			if !strings.Contains(read("MANIFEST")["text"].(string), "scope-check") {
				t.Fatal("regular manifest lost renderer label")
			}
			hooks, _ := read("HOOKS")["hooks"].([]any)
			if len(hooks) != 1 {
				t.Fatalf("expected one stored test hook, got %d", len(hooks))
			}
			hook := hooks[0].(map[string]any)["manifest"].(string)
			if !strings.Contains(hook, "stable-hook") || strings.Contains(hook, "scope-check") != (strategy != "NO_HOOKS") {
				t.Fatalf("unexpected renderer scope for stored hook (strategy=%s): %s", strategy, hook)
			}
		})
	}
}
