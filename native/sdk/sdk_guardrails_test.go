// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"encoding/pem"
	"fmt"
	"maps"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
)

func TestGuardrailWriteOrderAndInitialResourceSet(t *testing.T) {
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

func TestGuardrailHookWriteOrderAndNoHooksScope(t *testing.T) {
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

func TestPreviewSsaPassthroughGuardrailsAndLifecycle(t *testing.T) {
	srv := startMockK8s(t, "v1.35.2", "1", "35", "")
	defer srv.server.Close()

	chartDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(chartDir, "templates"), 0700)
	_ = os.WriteFile(filepath.Join(chartDir, "Chart.yaml"), []byte(
		"apiVersion: v2\nname: guarddemo\nversion: 1.0.0\ntype: application\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "values.yaml"), []byte(
		"msg: v1\naddArgoAnn: false\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "templates", "NOTES.txt"), []byte(
		"Deployed {{ .Release.Name }} msg={{ .Values.msg }}",
	), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "templates", "cm.yaml"), []byte(
		"apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-cm\n"+
			"{{- if .Values.addArgoAnn }}\n  annotations:\n    argocd.argoproj.io/tracking-id: test\n{{- end }}\n"+
			"data:\n  msg: {{ .Values.msg | quote }}\n---\n"+
			"apiVersion: v1\nkind: Secret\nmetadata:\n  name: {{ .Release.Name }}-sec\n"+
			"stringData:\n  token: topsecret\n",
	), 0600)
	pkgResp := dispatchJSON(t, "package", map[string]any{"chartPath": chartDir, "sourceDateEpochSeconds": 1700000000})
	chartB64 := pkgResp["result"].(map[string]any)["archiveBase64"].(string)

	// 1. Invalid wildcard pattern rejected with INVALID_REQUEST before cluster write
	badWildcard := dispatchJSON(t, "install", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "app"},
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"guardrails": map[string]any{"forbiddenAnnotationKeys": []string{"*"}},
	})
	if badWildcard["ok"] != false || badWildcard["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("expected INVALID_REQUEST on bare '*' wildcard: %v", badWildcard)
	}

	// 2. Non-dry-run hideSecret rejected with INVALID_REQUEST
	badHide := dispatchJSON(t, "install", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "app"},
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"hideSecret": true,
	})
	if badHide["ok"] != false || badHide["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("expected INVALID_REQUEST on non-dry-run hideSecret: %v", badHide)
	}

	// 3. Dry-run install & previewInstall with hideSecret=true omit Secret from manifest
	dryNoHide := dispatchJSON(t, "previewInstall", map[string]any{
		"mode":    "OFFLINE_RENDER",
		"release": map[string]any{"namespace": "prod", "name": "app"},
		"chart":   map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
	})
	dryHide := dispatchJSON(t, "previewInstall", map[string]any{
		"mode":       "OFFLINE_RENDER",
		"release":    map[string]any{"namespace": "prod", "name": "app"},
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"hideSecret": true,
	})
	if dryNoHide["ok"] != true || dryHide["ok"] != true {
		t.Fatalf("previewInstall failed: %v / %v", dryNoHide, dryHide)
	}
	if len(dryNoHide["result"].(map[string]any)["resources"].([]any)) != 2 ||
		len(dryHide["result"].(map[string]any)["resources"].([]any)) != 1 {
		t.Fatalf("expected hideSecret to omit Secret in preview: noHide=%v hide=%v", dryNoHide["result"], dryHide["result"])
	}

	// 4. Forbidden rendered annotation rejected with POLICY_VIOLATION + NOT_ATTEMPTED
	blockedRendered := dispatchJSON(t, "install", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "app"},
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"values":     map[string]any{"values": map[string]any{"addArgoAnn": true}},
		"guardrails": map[string]any{"forbiddenAnnotationKeys": []string{"argocd.argoproj.io/*"}},
	})
	if blockedRendered["ok"] != false ||
		blockedRendered["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
		blockedRendered["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("expected POLICY_VIOLATION/NOT_ATTEMPTED on rendered forbidden annotation: %v", blockedRendered)
	}

	// 5. Real install with fieldManager returns notes!
	inst := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"fieldManager":             "custom-install-mgr",
		"disableOpenApiValidation": true,
	})
	if inst["ok"] != true {
		t.Fatalf("install failed: %v", inst)
	}
	if notes, _ := inst["result"].(map[string]any)["notes"].(string); !strings.Contains(notes, "Deployed app msg=v1") {
		t.Fatalf("expected NOTES.txt in install result, got: %v", inst["result"])
	}

	// 6. previewServerSideUpgrade planSha256 binds disableHooks!
	ssaPrev1 := dispatchJSON(t, "previewServerSideUpgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"values":                   map[string]any{"values": map[string]any{"msg": "v2"}},
		"fieldManager":             "ssa-mgr",
		"disableHooks":             false,
		"disableOpenApiValidation": true,
	})
	ssaPrev2 := dispatchJSON(t, "previewServerSideUpgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"values":                   map[string]any{"values": map[string]any{"msg": "v2"}},
		"fieldManager":             "ssa-mgr",
		"disableHooks":             true,
		"skipCrds":                 true,
		"subNotes":                 true,
		"disableOpenApiValidation": true,
	})
	if ssaPrev1["ok"] != true || ssaPrev2["ok"] != true {
		t.Fatalf("previewServerSideUpgrade failed: %v / %v", ssaPrev1, ssaPrev2)
	}
	sha1 := ssaPrev1["result"].(map[string]any)["planSha256"].(string)
	sha2 := ssaPrev2["result"].(map[string]any)["planSha256"].(string)
	if sha1 == sha2 {
		t.Fatalf("expected planSha256 to differ when disableHooks/skipCrds differ: %s", sha1)
	}

	// Execute upgradeServerSide with rollbackOnFailure & cleanupOnFail & disableHooks
	ssaUpg := dispatchJSON(t, "upgradeServerSide", map[string]any{
		"preview": map[string]any{
			"connection":               srv.bearerConn(),
			"release":                  map[string]any{"namespace": "prod", "name": "app"},
			"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
			"values":                   map[string]any{"values": map[string]any{"msg": "v2"}},
			"fieldManager":             "ssa-mgr",
			"disableHooks":             true,
			"skipCrds":                 true,
			"subNotes":                 true,
			"disableOpenApiValidation": true,
		},
		"expectedPlanSha256": sha2,
		"rollbackOnFailure":  true,
		"cleanupOnFail":      true,
	})
	if ssaUpg["ok"] != true {
		t.Fatalf("upgradeServerSide failed: %v", ssaUpg)
	}
	if notes, _ := ssaUpg["result"].(map[string]any)["notes"].(string); !strings.Contains(notes, "msg=v2") {
		t.Fatalf("expected notes in upgradeServerSide result: %v", ssaUpg["result"])
	}

	// 7. Live cluster object carrying forbidden label rejected WITHOUT requireHelmOwnership!
	srv.mu.Lock()
	cmObj := srv.objects["v1/configmaps/prod/app-cm"]
	meta := cmObj["metadata"].(map[string]any)
	labels, _ := meta["labels"].(map[string]any)
	if labels == nil {
		labels = map[string]any{}
		meta["labels"] = labels
	}
	labels["fleet.cattle.io/managed"] = "true"
	srv.mu.Unlock()

	liveBlocked := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"values":                   map[string]any{"values": map[string]any{"msg": "v3"}},
		"disableOpenApiValidation": true,
		"guardrails":               map[string]any{"forbiddenLabelKeys": []string{"fleet.cattle.io/*"}},
	})
	if liveBlocked["ok"] != false ||
		liveBlocked["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
		liveBlocked["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("expected live forbiddenLabelKeys POLICY_VIOLATION/NOT_ATTEMPTED, got: %v", liveBlocked)
	}

	// Clear forbidden label and test uninstall(keepHistory=true) -> upgrade(installIfMissing=true)
	srv.mu.Lock()
	delete(labels, "fleet.cattle.io/managed")
	srv.mu.Unlock()

	uninst := dispatchJSON(t, "uninstall", map[string]any{
		"connection":  srv.bearerConn(),
		"release":     map[string]any{"namespace": "prod", "name": "app"},
		"keepHistory": true,
	})
	if uninst["ok"] != true {
		t.Fatalf("uninstall keepHistory failed: %v", uninst)
	}

	reinstalled := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"installIfMissing":         true,
		"fieldManager":             "reinstall-mgr",
		"disableOpenApiValidation": true,
	})
	if reinstalled["ok"] != true {
		t.Fatalf("upgrade(installIfMissing=true) on uninstalled keepHistory release failed: %v", reinstalled)
	}
	if reinstalled["result"].(map[string]any)["release"].(map[string]any)["status"] != "DEPLOYED" {
		t.Fatalf("expected DEPLOYED after reinstall: %v", reinstalled["result"])
	}
}

// P1-01: SSA upgradeServerSide with rollbackOnFailure=true must recover to rev 3
// on persistent PATCH failure instead of being blocked by PLAN_STALE, while still
// rejecting pre-write manifest drift before any write.
func TestSsaAutoRollbackAndPlanDriftDetection(t *testing.T) {
	srv := startMockK8s(t, "v1.35.2", "1", "35", "")
	defer srv.server.Close()

	chartDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(chartDir, "templates"), 0700)
	_ = os.WriteFile(filepath.Join(chartDir, "Chart.yaml"), []byte(
		"apiVersion: v2\nname: rbapp\nversion: 1.0.0\ntype: application\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "values.yaml"), []byte("msg: v1\n"), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "templates", "cm.yaml"), []byte(
		"apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-cm\ndata:\n  msg: {{ .Values.msg | quote }}\n",
	), 0600)
	pkgResp := dispatchJSON(t, "package", map[string]any{"chartPath": chartDir, "sourceDateEpochSeconds": 1700000000})
	chartB64 := pkgResp["result"].(map[string]any)["archiveBase64"].(string)

	inst := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"disableOpenApiValidation": true,
	})
	if inst["ok"] != true {
		t.Fatalf("install failed: %v", inst)
	}

	previewPayload := map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"values":                   map[string]any{"values": map[string]any{"msg": "v2"}},
		"fieldManager":             "ssa-rb",
		"disableOpenApiValidation": true,
	}
	prev := dispatchJSON(t, "previewServerSideUpgrade", previewPayload)
	if prev["ok"] != true {
		t.Fatalf("previewServerSideUpgrade failed: %v", prev)
	}
	planSHA := prev["result"].(map[string]any)["planSha256"].(string)

	// 1. Pre-write drift check: changing target values after approval must fail PLAN_STALE + NOT_ATTEMPTED
	driftedPreview := map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"values":                   map[string]any{"values": map[string]any{"msg": "v3-drifted"}},
		"fieldManager":             "ssa-rb",
		"disableOpenApiValidation": true,
	}
	driftResp := dispatchJSON(t, "upgradeServerSide", map[string]any{
		"preview":            driftedPreview,
		"expectedPlanSha256": planSHA,
		"rollbackOnFailure":  true,
	})
	if driftResp["ok"] != false ||
		driftResp["error"].(map[string]any)["code"] != "PLAN_STALE" ||
		driftResp["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("expected PLAN_STALE/NOT_ATTEMPTED on pre-write drift, got: %v", driftResp)
	}

	// 2. Inject HTTP 422 on 1st persistent ConfigMap PATCH -> automatic rollback creates rev 3 DEPLOYED!
	srv.mu.Lock()
	srv.failFirstPersistentPatchKind = "ConfigMap"
	srv.mu.Unlock()

	upgResp := dispatchJSON(t, "upgradeServerSide", map[string]any{
		"preview":            previewPayload,
		"expectedPlanSha256": planSHA,
		"rollbackOnFailure":  true,
		"waitStrategy":       "HOOK_ONLY",
	})
	if upgResp["ok"] != false {
		t.Fatalf("expected upgradeServerSide to report the injected PATCH error after rolling back, got: %v", upgResp)
	}
	errMap := upgResp["error"].(map[string]any)
	if errMap["code"] == "PLAN_STALE" {
		t.Fatalf("P1-01 regression: automatic rollback was blocked with PLAN_STALE: %v", upgResp)
	}

	// Verify history contains rev 3 DEPLOYED and live ConfigMap content restored to v1!
	histResp := dispatchJSON(t, "history", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "app"},
	})
	if histResp["ok"] != true {
		t.Fatalf("history failed: %v", histResp)
	}
	rels := histResp["result"].(map[string]any)["releases"].([]any)
	if len(rels) != 3 {
		t.Fatalf("expected 3 revisions (1 superseded, 2 failed, 3 rolled-back deployed), got %d: %v", len(rels), rels)
	}
	latest := rels[0].(map[string]any)
	if int(latest["revision"].(float64)) != 3 || latest["status"] != "DEPLOYED" {
		t.Fatalf("expected rev 3 DEPLOYED after rollbackOnFailure, got: %v", latest)
	}
	srv.mu.Lock()
	cmMsg := srv.objects["v1/configmaps/prod/app-cm"]["data"].(map[string]any)["msg"]
	srv.mu.Unlock()
	if cmMsg != "v1" {
		t.Fatalf("expected live ConfigMap restored to v1, got %v", cmMsg)
	}
}

// P1-02: Live forbidden metadata guardrails must cover resources about to be DELETED
// during upgrade, SSA upgrade, rollback, and all corresponding previews.
func TestGuardrailLiveDeletedObjectMetadataCheck(t *testing.T) {
	srv := startMockK8s(t, "v1.35.2", "1", "35", "")
	defer srv.server.Close()

	buildTwoObjChart := func(includeCM bool) string {
		dir := t.TempDir()
		_ = os.MkdirAll(filepath.Join(dir, "templates"), 0700)
		_ = os.WriteFile(filepath.Join(dir, "Chart.yaml"), []byte(
			"apiVersion: v2\nname: delguard\nversion: 1.0.0\ntype: application\n",
		), 0600)
		var tmpl strings.Builder
		if includeCM {
			tmpl.WriteString("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-cm\ndata:\n  k: v1\n---\n")
		}
		tmpl.WriteString("apiVersion: v1\nkind: Secret\nmetadata:\n  name: {{ .Release.Name }}-sec\nstringData:\n  s: ok\n")
		_ = os.WriteFile(filepath.Join(dir, "templates", "all.yaml"), []byte(tmpl.String()), 0600)
		res := dispatchJSON(t, "package", map[string]any{"chartPath": dir, "sourceDateEpochSeconds": 1700000000})
		return res["result"].(map[string]any)["archiveBase64"].(string)
	}

	chartWithCM := buildTwoObjChart(true)
	chartWithoutCM := buildTwoObjChart(false)

	// Install rev 1 (without CM) then upgrade to rev 2 (with CM) so we can also test rollback deleting CM!
	if r := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartWithoutCM},
		"disableOpenApiValidation": true,
	}); r["ok"] != true {
		t.Fatalf("install rev 1 failed: %v", r)
	}
	if r := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartWithCM},
		"disableOpenApiValidation": true,
	}); r["ok"] != true {
		t.Fatalf("upgrade rev 2 failed: %v", r)
	}

	// Mark live ConfigMap with forbidden label
	srv.mu.Lock()
	cmMeta := srv.objects["v1/configmaps/prod/app-cm"]["metadata"].(map[string]any)
	labels, _ := cmMeta["labels"].(map[string]any)
	if labels == nil {
		labels = map[string]any{}
		cmMeta["labels"] = labels
	}
	labels["fleet.cattle.io/managed"] = "true"
	srv.mu.Unlock()

	gp := map[string]any{"forbiddenLabelKeys": []string{"fleet.cattle.io/*"}}

	assertBlocked := func(op string, payload map[string]any, isMutation bool) {
		t.Helper()
		resp := dispatchJSON(t, op, payload)
		if resp["ok"] != false || resp["error"].(map[string]any)["code"] != "POLICY_VIOLATION" {
			t.Fatalf("P1-02: %s should reject deleting protected object with POLICY_VIOLATION, got: %v", op, resp)
		}
		if isMutation && resp["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
			t.Fatalf("P1-02: %s should report NOT_ATTEMPTED, got: %v", op, resp)
		}
	}

	assertBlocked("previewUpgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartWithoutCM},
		"disableOpenApiValidation": true,
		"guardrails":               gp,
	}, false)

	assertBlocked("upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartWithoutCM},
		"disableOpenApiValidation": true,
		"guardrails":               gp,
	}, true)

	assertBlocked("previewServerSideUpgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartWithoutCM},
		"disableOpenApiValidation": true,
		"guardrails":               gp,
	}, false)

	assertBlocked("previewRollback", map[string]any{
		"connection":     srv.bearerConn(),
		"release":        map[string]any{"namespace": "prod", "name": "app"},
		"targetRevision": 1,
		"guardrails":     gp,
	}, false)

	assertBlocked("rollback", map[string]any{
		"connection":     srv.bearerConn(),
		"release":        map[string]any{"namespace": "prod", "name": "app"},
		"targetRevision": 1,
		"guardrails":     gp,
	}, true)

	// Confirm ConfigMap was NOT deleted and history is still at 2 revisions
	srv.mu.Lock()
	_, cmStillExists := srv.objects["v1/configmaps/prod/app-cm"]
	srv.mu.Unlock()
	if !cmStillExists {
		t.Fatal("P1-02: protected ConfigMap was unexpectedly deleted")
	}
	hist := dispatchJSON(t, "history", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "app"},
	})
	if len(hist["result"].(map[string]any)["releases"].([]any)) != 2 {
		t.Fatalf("P1-02: release history should remain unchanged at 2: %v", hist["result"])
	}
}

// P1-04: upgrade(installIfMissing=true) on a keepHistory UNINSTALLED release must
// enforce expectedLatestRevision and expectedManifestSha256 before reinstalling.
func TestGuardrailKeepHistoryReinstallOptimisticConcurrency(t *testing.T) {
	srv := startMockK8s(t, "v1.35.2", "1", "35", "")
	defer srv.server.Close()

	chartB64 := buildInMemoryChart(t, "1.0.0", "")
	inst := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"disableOpenApiValidation": true,
	})
	if inst["ok"] != true {
		t.Fatalf("install failed: %v", inst)
	}
	manifestSHA := inst["result"].(map[string]any)["manifestSha256"].(string)

	if u := dispatchJSON(t, "uninstall", map[string]any{
		"connection":  srv.bearerConn(),
		"release":     map[string]any{"namespace": "prod", "name": "app"},
		"keepHistory": true,
	}); u["ok"] != true {
		t.Fatalf("uninstall keepHistory failed: %v", u)
	}

	// Wrong expectedLatestRevision -> REVISION_CONFLICT + NOT_ATTEMPTED
	badRev := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"installIfMissing":         true,
		"disableOpenApiValidation": true,
		"guardrails":               map[string]any{"expectedLatestRevision": 999},
	})
	if badRev["ok"] != false || badRev["error"].(map[string]any)["code"] != "REVISION_CONFLICT" ||
		badRev["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("P1-04: expected REVISION_CONFLICT/NOT_ATTEMPTED, got: %v", badRev)
	}

	// Wrong expectedManifestSha256 -> POLICY_VIOLATION + NOT_ATTEMPTED
	badSHA := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"installIfMissing":         true,
		"disableOpenApiValidation": true,
		"guardrails":               map[string]any{"expectedManifestSha256": strings.Repeat("0", 64)},
	})
	if badSHA["ok"] != false || badSHA["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
		badSHA["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("P1-04: expected POLICY_VIOLATION/NOT_ATTEMPTED, got: %v", badSHA)
	}

	// Confirm history still has only 1 revision (uninstalled)
	histBefore := dispatchJSON(t, "history", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "app"},
	})
	if len(histBefore["result"].(map[string]any)["releases"].([]any)) != 1 {
		t.Fatalf("P1-04: failed checks must not modify history: %v", histBefore)
	}

	// Both matching -> succeeds with rev 2 DEPLOYED!
	okReinstall := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"installIfMissing":         true,
		"disableOpenApiValidation": true,
		"guardrails": map[string]any{
			"expectedLatestRevision": 1,
			"expectedManifestSha256": manifestSHA,
		},
	})
	if okReinstall["ok"] != true || okReinstall["result"].(map[string]any)["release"].(map[string]any)["status"] != "DEPLOYED" {
		t.Fatalf("P1-04: expected matching pins to allow reinstall, got: %v", okReinstall)
	}

	// Fresh release with no history: succeeds when unset, fails when revision pinned
	freshPinned := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "brandnew"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"installIfMissing":         true,
		"disableOpenApiValidation": true,
		"guardrails":               map[string]any{"expectedLatestRevision": 1},
	})
	if freshPinned["ok"] != false || freshPinned["error"].(map[string]any)["code"] != "REVISION_CONFLICT" {
		t.Fatalf("P1-04: fresh release with pinned expectedLatestRevision should fail, got: %v", freshPinned)
	}
	freshOk := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "brandnew"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"installIfMissing":         true,
		"disableOpenApiValidation": true,
	})
	if freshOk["ok"] != true {
		t.Fatalf("P1-04: fresh installIfMissing without pin should succeed, got: %v", freshOk)
	}
}

// P1-05: Forbidden annotation/label guardrails must inspect Hook manifests across
// install (including PostRenderStrategy.NO_HOOKS), upgrade, rollback, uninstall, testRelease, and previews.
func TestGuardrailHookForbiddenMetadata(t *testing.T) {
	srv := startMockK8s(t, "v1.35.2", "1", "35", "")
	defer srv.server.Close()

	makeHookChart := func(withForbiddenHook bool) string {
		dir := t.TempDir()
		_ = os.MkdirAll(filepath.Join(dir, "templates"), 0700)
		_ = os.WriteFile(filepath.Join(dir, "Chart.yaml"), []byte(
			"apiVersion: v2\nname: hookguard\nversion: 1.0.0\ntype: application\n",
		), 0600)
		_ = os.WriteFile(filepath.Join(dir, "templates", "cm.yaml"), []byte(
			"apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-cm\ndata:\n  ok: \"1\"\n",
		), 0600)
		if withForbiddenHook {
			_ = os.WriteFile(filepath.Join(dir, "templates", "hook.yaml"), []byte(
				"apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-hk\n"+
					"  labels:\n    fleet.cattle.io/managed: \"true\"\n"+
					"  annotations:\n    \"helm.sh/hook\": pre-install,pre-upgrade,pre-rollback,pre-delete,test\n"+
					"data:\n  h: \"1\"\n",
			), 0600)
		}
		res := dispatchJSON(t, "package", map[string]any{"chartPath": dir, "sourceDateEpochSeconds": 1700000000})
		return res["result"].(map[string]any)["archiveBase64"].(string)
	}

	cleanChart := makeHookChart(false)
	badHookChart := makeHookChart(true)
	gp := map[string]any{"forbiddenLabelKeys": []string{"fleet.cattle.io/*"}}

	// 1. Install (including with PostRenderStrategy=NO_HOOKS) rejected pre-write with zero release storage writes
	instBad := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "h-inst"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": badHookChart},
		"disableOpenApiValidation": true,
		"postRenderer":             map[string]any{"strategy": "NO_HOOKS", "addLabels": map[string]string{"x": "1"}},
		"guardrails":               gp,
	})
	if instBad["ok"] != false || instBad["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
		instBad["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("P1-05: install should reject forbidden hook metadata pre-write, got: %v", instBad)
	}

	// 2. Install clean rev 1 -> upgrade with forbidden hook rejected pre-write
	if r := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "h-upg"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": cleanChart},
		"disableOpenApiValidation": true,
	}); r["ok"] != true {
		t.Fatalf("clean install failed: %v", r)
	}
	for _, op := range []string{"previewUpgrade", "previewServerSideUpgrade", "upgrade"} {
		resp := dispatchJSON(t, op, map[string]any{
			"connection":               srv.bearerConn(),
			"release":                  map[string]any{"namespace": "prod", "name": "h-upg"},
			"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": badHookChart},
			"disableOpenApiValidation": true,
			"guardrails":               gp,
		})
		if resp["ok"] != false || resp["error"].(map[string]any)["code"] != "POLICY_VIOLATION" {
			t.Fatalf("P1-05: %s should reject forbidden hook metadata, got: %v", op, resp)
		}
		if op == "upgrade" && resp["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
			t.Fatalf("P1-05: upgrade must not persist release when hook forbidden: %v", resp)
		}
	}

	// 3. Install badHookChart WITHOUT guardrails (disableHooks=true) -> test rollback, uninstall, testRelease WITH guardrails!
	if r := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "h-hist"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": badHookChart},
		"disableHooks":             true,
		"disableOpenApiValidation": true,
	}); r["ok"] != true {
		t.Fatalf("seed install rev 1 failed: %v", r)
	}
	// testRelease against rev 1 (which stores the forbidden test hook) rejected pre-execution!
	testBad := dispatchJSON(t, "testRelease", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "h-hist"},
		"guardrails": gp,
	})
	if testBad["ok"] != false || testBad["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
		testBad["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("P1-05: testRelease should reject forbidden test hook pre-execution, got: %v", testBad)
	}
	// Upgrade to clean rev 2 -> rollback to rev 1 (carrying forbidden hook) rejected pre-write!
	if r := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "h-hist"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": cleanChart},
		"disableOpenApiValidation": true,
	}); r["ok"] != true {
		t.Fatalf("upgrade to clean rev 2 failed: %v", r)
	}
	rbBad := dispatchJSON(t, "rollback", map[string]any{
		"connection":     srv.bearerConn(),
		"release":        map[string]any{"namespace": "prod", "name": "h-hist"},
		"targetRevision": 1,
		"guardrails":     gp,
	})
	if rbBad["ok"] != false || rbBad["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
		rbBad["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("P1-05: rollback to revision with forbidden hook should fail pre-write, got: %v", rbBad)
	}
}

// P1-02 acceptance regression: retrying an upgrade after a FAILED revision over an earlier
// DEPLOYED baseline must resolve Helm's actual DEPLOYED baseline separately from the latest
// revision (used for optimistic concurrency), rejecting deletion of protected live objects
// across previewUpgrade, upgrade, previewServerSideUpgrade, upgradeServerSide (including
// TOCTOU labeling after preview), and requireSameResourceSet.
func TestGuardrailRetryFailedUpgradeProtectedBaseline(t *testing.T) {
	const cm = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: app-cm\ndata:\n  msg: initial\n"
	const secret = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: app-sec\nstringData:\n  msg: initial\n"

	makeChart := func(t *testing.T, manifest string) map[string]any {
		t.Helper()
		dir := t.TempDir()
		_ = os.MkdirAll(filepath.Join(dir, "templates"), 0700)
		_ = os.WriteFile(filepath.Join(dir, "Chart.yaml"), []byte("apiVersion: v2\nname: retryguard\nversion: 1.0.0\n"), 0600)
		_ = os.WriteFile(filepath.Join(dir, "templates", "all.yaml"), []byte(manifest), 0600)
		p := dispatchJSON(t, "package", map[string]any{"chartPath": dir, "sourceDateEpochSeconds": 1700000000})
		if p["ok"] != true {
			t.Fatalf("package failed: %v", p)
		}
		return map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": p["result"].(map[string]any)["archiveBase64"]}
	}

	setupFailedOverDeployed := func(t *testing.T) (*mockK8sServer, *atomic.Int32, map[string]any) {
		t.Helper()
		srv := startMockK8s(t, "v1.35.2", "1", "35", "")
		t.Cleanup(srv.server.Close)
		var deletes atomic.Int32
		srv.server.Config.Handler = http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if r.Method == "DELETE" && r.URL.Path == "/api/v1/namespaces/prod/configmaps/app-cm" && r.URL.Query().Get("dryRun") == "" {
				deletes.Add(1)
			}
			srv.serve(w, r)
		})
		identity := map[string]any{
			"connection": srv.bearerConn(),
			"release":    map[string]any{"namespace": "prod", "name": "app"},
		}
		ins := maps.Clone(identity)
		ins["disableOpenApiValidation"] = true
		ins["chart"] = makeChart(t, cm+"---\n"+secret)
		if r := dispatchJSON(t, "install", ins); r["ok"] != true {
			t.Fatalf("install rev 1 failed: %v", r)
		}
		// Persist rev 2 as FAILED before deletion phase by failing persistent Secret PATCH with 422.
		srv.mu.Lock()
		srv.failFirstPersistentPatchKind = "Secret"
		srv.mu.Unlock()
		failUpg := maps.Clone(identity)
		failUpg["disableOpenApiValidation"] = true
		failUpg["chart"] = makeChart(t, strings.ReplaceAll(secret, "initial", "second"))
		if r := dispatchJSON(t, "upgrade", failUpg); r["ok"] != false {
			t.Fatalf("expected rev 2 failure, got: %v", r)
		}
		hist := dispatchJSON(t, "history", identity)["result"].(map[string]any)["releases"].([]any)
		if len(hist) != 2 || hist[0].(map[string]any)["status"] != "FAILED" || hist[1].(map[string]any)["status"] != "DEPLOYED" {
			t.Fatalf("expected rev 2 FAILED over rev 1 DEPLOYED, got: %v", hist)
		}
		return srv, &deletes, identity
	}

	t.Run("plainRetryAndOptimisticConcurrencySplit", func(t *testing.T) {
		srv, deletes, identity := setupFailedOverDeployed(t)
		retryChart := makeChart(t, secret)

		// Without guardrails, previewUpgrade must diff against DEPLOYED rev 1 and report app-cm DELETE.
		cleanPrev := maps.Clone(identity)
		cleanPrev["disableOpenApiValidation"] = true
		cleanPrev["chart"] = retryChart
		prevRes := dispatchJSON(t, "previewUpgrade", cleanPrev)
		if prevRes["ok"] != true {
			t.Fatalf("clean previewUpgrade failed: %v", prevRes)
		}
		sawCMDelete := false
		for _, item := range prevRes["result"].(map[string]any)["resources"].([]any) {
			m := item.(map[string]any)
			if m["kind"] == "ConfigMap" && m["name"] == "app-cm" && m["action"] == "DELETE" {
				sawCMDelete = true
			}
		}
		if !sawCMDelete {
			t.Fatalf("expected previewUpgrade to diff against DEPLOYED rev 1 and show app-cm DELETE, got: %v", prevRes["result"])
		}

		// Protect live app-cm with forbidden label.
		srv.mu.Lock()
		srv.objects["v1/configmaps/prod/app-cm"]["metadata"].(map[string]any)["labels"] = map[string]any{"fleet.cattle.io/managed": "true"}
		srv.mu.Unlock()

		// Optimistic concurrency still validates against LATEST revision (rev 2), NOT baseline rev 1.
		wrongRevReq := maps.Clone(identity)
		wrongRevReq["disableOpenApiValidation"] = true
		wrongRevReq["chart"] = retryChart
		wrongRevReq["guardrails"] = map[string]any{"expectedLatestRevision": 1}
		wrongRevResp := dispatchJSON(t, "upgrade", wrongRevReq)
		if wrongRevResp["ok"] != false || wrongRevResp["error"].(map[string]any)["code"] != "REVISION_CONFLICT" {
			t.Fatalf("expected REVISION_CONFLICT for expectedLatestRevision=1 when latest is rev 2, got: %v", wrongRevResp)
		}

		// With forbiddenLabelKeys + correct expectedLatestRevision=2, both previewUpgrade and upgrade must reject.
		req := maps.Clone(identity)
		req["disableOpenApiValidation"] = true
		req["chart"] = retryChart
		req["guardrails"] = map[string]any{
			"expectedLatestRevision": 2,
			"forbiddenLabelKeys":     []string{"fleet.cattle.io/*"},
		}
		if r := dispatchJSON(t, "previewUpgrade", req); r["ok"] != false || r["error"].(map[string]any)["code"] != "POLICY_VIOLATION" {
			t.Fatalf("previewUpgrade missed protected baseline deletion: %v", r)
		}
		upgResp := dispatchJSON(t, "upgrade", req)
		if upgResp["ok"] != false || upgResp["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
			upgResp["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
			t.Fatalf("upgrade missed protected baseline deletion: %v", upgResp)
		}
		hist := dispatchJSON(t, "history", identity)["result"].(map[string]any)["releases"].([]any)
		srv.mu.Lock()
		_, exists := srv.objects["v1/configmaps/prod/app-cm"]
		srv.mu.Unlock()
		if len(hist) != 2 || deletes.Load() != 0 || !exists {
			t.Fatalf("protected app-cm was mutated: hist=%d deletes=%d exists=%v", len(hist), deletes.Load(), exists)
		}
	})

	t.Run("ssaRetryPreviewAndPostPreviewToctou", func(t *testing.T) {
		srv, deletes, identity := setupFailedOverDeployed(t)
		retryChart := makeChart(t, secret)
		prevReq := maps.Clone(identity)
		prevReq["disableOpenApiValidation"] = true
		prevReq["chart"] = retryChart
		prevReq["guardrails"] = map[string]any{"forbiddenLabelKeys": []string{"fleet.cattle.io/*"}}

		// 1. Obtain planSha256 BEFORE app-cm gets the forbidden label.
		approvedPrev := dispatchJSON(t, "previewServerSideUpgrade", prevReq)
		if approvedPrev["ok"] != true {
			t.Fatalf("initial clean SSA preview failed: %v", approvedPrev)
		}
		planSHA := approvedPrev["result"].(map[string]any)["planSha256"].(string)

		// 2. Now label live app-cm with forbidden label.
		srv.mu.Lock()
		srv.objects["v1/configmaps/prod/app-cm"]["metadata"].(map[string]any)["labels"] = map[string]any{"fleet.cattle.io/managed": "true"}
		srv.mu.Unlock()

		// 3. New SSA preview must reject and not produce a plan.
		blockedPrev := dispatchJSON(t, "previewServerSideUpgrade", prevReq)
		if blockedPrev["ok"] != false || blockedPrev["error"].(map[string]any)["code"] != "POLICY_VIOLATION" {
			t.Fatalf("previewServerSideUpgrade missed protected baseline deletion: %v", blockedPrev)
		}

		// 4. Executing upgradeServerSide with the earlier planSha256 must also reject before any write.
		execResp := dispatchJSON(t, "upgradeServerSide", map[string]any{
			"preview":            prevReq,
			"expectedPlanSha256": planSHA,
		})
		if execResp["ok"] != false || execResp["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
			execResp["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
			t.Fatalf("upgradeServerSide missed protected baseline deletion: %v", execResp)
		}
		hist := dispatchJSON(t, "history", identity)["result"].(map[string]any)["releases"].([]any)
		srv.mu.Lock()
		_, exists := srv.objects["v1/configmaps/prod/app-cm"]
		srv.mu.Unlock()
		if len(hist) != 2 || deletes.Load() != 0 || !exists {
			t.Fatalf("SSA retry mutated protected app-cm: hist=%d deletes=%d exists=%v", len(hist), deletes.Load(), exists)
		}
	})

	t.Run("requireSameResourceSetUsesDeployedBaseline", func(t *testing.T) {
		_, deletes, identity := setupFailedOverDeployed(t)
		req := maps.Clone(identity)
		req["disableOpenApiValidation"] = true
		req["chart"] = makeChart(t, secret)
		req["guardrails"] = map[string]any{"requireSameResourceSet": true}
		resp := dispatchJSON(t, "upgrade", req)
		if resp["ok"] != false || resp["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
			resp["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
			t.Fatalf("requireSameResourceSet failed to compare against DEPLOYED baseline rev 1: %v", resp)
		}
		if deletes.Load() != 0 {
			t.Fatalf("expected 0 deletes, got %d", deletes.Load())
		}
	})
}

// P1-05 acceptance regression: rollbackOnFailure must validate candidate recovery targets'
// manifests, hooks, and live hook objects BEFORE the primary upgrade write AND re-enforce
// them inside guardedStorageDriver secondary Create, while keeping clean guarded rollbacks working.
func TestGuardrailAutoRollbackForbiddenHookAndLiveHook(t *testing.T) {
	const cm = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: app-cm\ndata:\n  msg: initial\n"
	const secret = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: app-sec\nstringData:\n  msg: initial\n"
	const labeledHook = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: blocked-hook\n  annotations:\n    helm.sh/hook: pre-rollback\n  labels:\n    fleet.cattle.io/managed: \"true\"\n"
	const cleanHook = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: blocked-hook\n  annotations:\n    helm.sh/hook: pre-rollback\n"

	makeChart := func(t *testing.T, manifest string) map[string]any {
		t.Helper()
		dir := t.TempDir()
		_ = os.MkdirAll(filepath.Join(dir, "templates"), 0700)
		_ = os.WriteFile(filepath.Join(dir, "Chart.yaml"), []byte("apiVersion: v2\nname: autorbguard\nversion: 1.0.0\n"), 0600)
		_ = os.WriteFile(filepath.Join(dir, "templates", "all.yaml"), []byte(manifest), 0600)
		p := dispatchJSON(t, "package", map[string]any{"chartPath": dir, "sourceDateEpochSeconds": 1700000000})
		if p["ok"] != true {
			t.Fatalf("package failed: %v", p)
		}
		return map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": p["result"].(map[string]any)["archiveBase64"]}
	}

	for _, tc := range []struct {
		name           string
		ssa            bool
		hookYAML       string
		labelLiveHook  bool
		labelMidFlight bool
	}{
		{name: "plainForbiddenHookManifest", ssa: false, hookYAML: labeledHook, labelLiveHook: true},
		{name: "ssaForbiddenHookManifest", ssa: true, hookYAML: labeledHook, labelLiveHook: true},
		{name: "plainLiveOnlyProtectedHook", ssa: false, hookYAML: cleanHook, labelLiveHook: true},
		{name: "ssaLiveOnlyProtectedHook", ssa: true, hookYAML: cleanHook, labelLiveHook: true},
		{name: "midFlightSecondaryCreateBlocksLiveHook", ssa: true, hookYAML: cleanHook, labelLiveHook: false, labelMidFlight: true},
	} {
		t.Run(tc.name, func(t *testing.T) {
			srv := startMockK8s(t, "v1.35.2", "1", "35", "")
			defer srv.server.Close()
			var hookDeletes atomic.Int32
			srv.server.Config.Handler = http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if r.Method == "DELETE" && r.URL.Path == "/api/v1/namespaces/prod/configmaps/blocked-hook" && r.URL.Query().Get("dryRun") == "" {
					hookDeletes.Add(1)
				}
				// Simulate a controller labeling live blocked-hook right as the primary ConfigMap PATCH fails.
				if tc.labelMidFlight && r.Method == "PATCH" && r.URL.Path == "/api/v1/namespaces/prod/configmaps/app-cm" && r.URL.Query().Get("dryRun") == "" {
					srv.mu.Lock()
					if obj := srv.objects["v1/configmaps/prod/blocked-hook"]; obj != nil {
						obj["metadata"].(map[string]any)["labels"] = map[string]any{"fleet.cattle.io/managed": "true"}
					}
					srv.mu.Unlock()
				}
				srv.serve(w, r)
			})
			identity := map[string]any{
				"connection": srv.bearerConn(),
				"release":    map[string]any{"namespace": "prod", "name": "app"},
			}
			ins := maps.Clone(identity)
			ins["disableOpenApiValidation"] = true
			ins["chart"] = makeChart(t, cm+"---\n"+secret+"---\n"+tc.hookYAML)
			if r := dispatchJSON(t, "install", ins); r["ok"] != true {
				t.Fatalf("install rev 1 failed: %v", r)
			}
			// Seed existing live hook object (which Helm's before-hook-creation would DELETE).
			srv.mu.Lock()
			obj := deepCloneMap(srv.objects["v1/configmaps/prod/app-cm"])
			meta := obj["metadata"].(map[string]any)
			meta["name"] = "blocked-hook"
			meta["uid"] = srv.nextUID()
			meta["annotations"] = map[string]any{"helm.sh/hook": "pre-rollback"}
			if tc.labelLiveHook {
				meta["labels"] = map[string]any{"fleet.cattle.io/managed": "true"}
			}
			srv.objects["v1/configmaps/prod/blocked-hook"] = obj
			srv.failFirstPersistentPatchKind = "ConfigMap"
			srv.mu.Unlock()

			upgReq := maps.Clone(identity)
			upgReq["disableOpenApiValidation"] = true
			upgReq["chart"] = makeChart(t, strings.ReplaceAll(cm, "initial", "second")+"---\n"+secret)
			upgReq["guardrails"] = map[string]any{"forbiddenLabelKeys": []string{"fleet.cattle.io/*"}}

			var res map[string]any
			if tc.ssa {
				pre := dispatchJSON(t, "previewServerSideUpgrade", upgReq)
				if pre["ok"] != true {
					t.Fatalf("previewServerSideUpgrade failed: %v", pre)
				}
				res = dispatchJSON(t, "upgradeServerSide", map[string]any{
					"preview":            upgReq,
					"expectedPlanSha256": pre["result"].(map[string]any)["planSha256"],
					"rollbackOnFailure":  true,
				})
			} else {
				upgReq["rollbackOnFailure"] = true
				res = dispatchJSON(t, "upgrade", upgReq)
			}

			hist := dispatchJSON(t, "history", identity)["result"].(map[string]any)["releases"].([]any)
			srv.mu.Lock()
			_, hookExists := srv.objects["v1/configmaps/prod/blocked-hook"]
			srv.mu.Unlock()

			if hookDeletes.Load() != 0 || !hookExists {
				t.Fatalf("protected blocked-hook received DELETE=%d exists=%v res=%v", hookDeletes.Load(), hookExists, res)
			}
			if tc.labelMidFlight {
				// Primary rev 2 persisted and failed with 422, secondary rollback rev 3 blocked before hook delete.
				if res["ok"] != false || len(hist) != 2 {
					t.Fatalf("expected mid-flight rollback block with 2 revisions, got ok=%v len=%d res=%v", res["ok"], len(hist), res)
				}
			} else {
				if res["ok"] != false || res["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
					res["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" || len(hist) != 1 {
					t.Fatalf("expected preflight POLICY_VIOLATION/NOT_ATTEMPTED with 1 revision, got len=%d res=%v", len(hist), res)
				}
			}
		})
	}

	t.Run("cleanGuardedAutoRollbackStillSucceeds", func(t *testing.T) {
		srv := startMockK8s(t, "v1.35.2", "1", "35", "")
		defer srv.server.Close()
		identity := map[string]any{
			"connection": srv.bearerConn(),
			"release":    map[string]any{"namespace": "prod", "name": "app"},
		}
		ins := maps.Clone(identity)
		ins["disableOpenApiValidation"] = true
		ins["chart"] = makeChart(t, cm+"---\n"+secret)
		if r := dispatchJSON(t, "install", ins); r["ok"] != true {
			t.Fatalf("install rev 1 failed: %v", r)
		}
		upgReq := maps.Clone(identity)
		upgReq["disableOpenApiValidation"] = true
		upgReq["chart"] = makeChart(t, strings.ReplaceAll(cm, "initial", "second")+"---\n"+secret)
		upgReq["guardrails"] = map[string]any{"forbiddenLabelKeys": []string{"fleet.cattle.io/*"}}
		pre := dispatchJSON(t, "previewServerSideUpgrade", upgReq)
		if pre["ok"] != true {
			t.Fatalf("preview failed: %v", pre)
		}
		srv.mu.Lock()
		srv.failFirstPersistentPatchKind = "ConfigMap"
		srv.mu.Unlock()
		res := dispatchJSON(t, "upgradeServerSide", map[string]any{
			"preview":            upgReq,
			"expectedPlanSha256": pre["result"].(map[string]any)["planSha256"],
			"rollbackOnFailure":  true,
		})
		if res["ok"] != false || res["error"].(map[string]any)["code"] == "POLICY_VIOLATION" || res["error"].(map[string]any)["code"] == "PLAN_STALE" {
			t.Fatalf("expected original 422 error preserved after clean rollback, got: %v", res)
		}
		hist := dispatchJSON(t, "history", identity)["result"].(map[string]any)["releases"].([]any)
		if len(hist) != 3 || hist[0].(map[string]any)["status"] != "DEPLOYED" {
			t.Fatalf("expected rev 3 DEPLOYED after clean guarded rollback, got: %v", hist)
		}
		srv.mu.Lock()
		msg := srv.objects["v1/configmaps/prod/app-cm"]["data"].(map[string]any)["msg"]
		srv.mu.Unlock()
		if msg != "initial" {
			t.Fatalf("expected ConfigMap restored to initial, got: %v", msg)
		}
	})
}

// P2-06 acceptance regression: STORE_ONLY_TEST_HOOKS and non-executing hooks must keep
// preview and execution parity (checking rendered hook metadata unconditionally while
// checking live namesake objects only for hooks that will actually execute).
func TestGuardrailStoreOnlyAndNonExecutingHookPreviewParity(t *testing.T) {
	makeChart := func(t *testing.T, hookYAML string) map[string]any {
		t.Helper()
		dir := t.TempDir()
		_ = os.MkdirAll(filepath.Join(dir, "templates"), 0700)
		for name, content := range map[string]string{
			"Chart.yaml":          "apiVersion: v2\nname: storeonly\nversion: 1.0.0\n",
			"templates/app.yaml":  "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: app-cm\n",
			"templates/hook.yaml": hookYAML,
		} {
			_ = os.WriteFile(filepath.Join(dir, name), []byte(content), 0600)
		}
		p := dispatchJSON(t, "package", map[string]any{"chartPath": dir, "sourceDateEpochSeconds": 1700000000})
		if p["ok"] != true {
			t.Fatalf("package failed: %v", p)
		}
		return map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": p["result"].(map[string]any)["archiveBase64"]}
	}

	const cleanTestHook = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: saved-hook\n  annotations:\n    helm.sh/hook: test\n"
	const forbiddenTestHook = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: saved-hook\n  annotations:\n    helm.sh/hook: test\n  labels:\n    protected.example/owner: chart\n"
	const cleanPreUpgradeHook = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: saved-hook\n  annotations:\n    helm.sh/hook: pre-upgrade\n"

	seedLiveProtected := func(srv *mockK8sServer) string {
		srv.mu.Lock()
		defer srv.mu.Unlock()
		uid := srv.nextUID()
		srv.objects["v1/configmaps/prod/saved-hook"] = map[string]any{
			"apiVersion": "v1",
			"kind":       "ConfigMap",
			"metadata": map[string]any{
				"namespace": "prod",
				"name":      "saved-hook",
				"uid":       uid,
				"labels":    map[string]any{"protected.example/owner": "other"},
			},
		}
		return uid
	}

	t.Run("storeOnlyCleanHookPreviewAndExecParity", func(t *testing.T) {
		for _, hookCase := range []struct {
			name     string
			hookYAML string
		}{
			{name: "testHook", hookYAML: cleanTestHook},
			{name: "preUpgradeHook", hookYAML: cleanPreUpgradeHook},
		} {
			t.Run(hookCase.name, func(t *testing.T) {
				srv := startMockK8s(t, "v1.35.2", "1", "35", "")
				defer srv.server.Close()
				beforeUID := seedLiveProtected(srv)
				base := map[string]any{
					"connection":               srv.bearerConn(),
					"release":                  map[string]any{"namespace": "prod", "name": "app"},
					"chart":                    makeChart(t, hookCase.hookYAML),
					"disableOpenApiValidation": true,
					"guardrails": map[string]any{
						"testHookPolicy":     "STORE_ONLY_TEST_HOOKS",
						"forbiddenLabelKeys": []string{"protected.example/*"},
					},
				}

				for _, mode := range []string{"HELM_CLUSTER_PREVIEW", "SERVER_DRY_RUN"} {
					pReq := maps.Clone(base)
					pReq["mode"] = mode
					if r := dispatchJSON(t, "previewInstall", pReq); r["ok"] != true {
						t.Fatalf("previewInstall(%s) failed under STORE_ONLY_TEST_HOOKS: %v", mode, r)
					}
				}
				if r := dispatchJSON(t, "install", base); r["ok"] != true {
					t.Fatalf("install failed under STORE_ONLY_TEST_HOOKS: %v", r)
				}
				if r := dispatchJSON(t, "previewUpgrade", base); r["ok"] != true {
					t.Fatalf("previewUpgrade failed under STORE_ONLY_TEST_HOOKS: %v", r)
				}
				ssaPrev := dispatchJSON(t, "previewServerSideUpgrade", base)
				if ssaPrev["ok"] != true {
					t.Fatalf("previewServerSideUpgrade failed under STORE_ONLY_TEST_HOOKS: %v", ssaPrev)
				}
				if r := dispatchJSON(t, "upgradeServerSide", map[string]any{
					"preview":            base,
					"expectedPlanSha256": ssaPrev["result"].(map[string]any)["planSha256"],
				}); r["ok"] != true {
					t.Fatalf("upgradeServerSide failed under STORE_ONLY_TEST_HOOKS: %v", r)
				}
				if r := dispatchJSON(t, "upgrade", base); r["ok"] != true {
					t.Fatalf("upgrade failed under STORE_ONLY_TEST_HOOKS: %v", r)
				}

				srv.mu.Lock()
				live := srv.objects["v1/configmaps/prod/saved-hook"]
				srv.mu.Unlock()
				if live == nil || live["metadata"].(map[string]any)["uid"] != beforeUID {
					t.Fatalf("live protected object was deleted or replaced: %v", live)
				}
			})
		}
	})

	t.Run("storeOnlyStillRejectsForbiddenRenderedHook", func(t *testing.T) {
		srv := startMockK8s(t, "v1.35.2", "1", "35", "")
		defer srv.server.Close()
		identity := map[string]any{
			"connection": srv.bearerConn(),
			"release":    map[string]any{"namespace": "prod", "name": "app"},
		}
		// Install clean baseline first so upgrade previews/executions can also be verified.
		initReq := maps.Clone(identity)
		initReq["chart"] = makeChart(t, cleanTestHook)
		initReq["disableOpenApiValidation"] = true
		if r := dispatchJSON(t, "install", initReq); r["ok"] != true {
			t.Fatalf("baseline install failed: %v", r)
		}

		badReq := maps.Clone(identity)
		badReq["chart"] = makeChart(t, forbiddenTestHook)
		badReq["disableOpenApiValidation"] = true
		badReq["guardrails"] = map[string]any{
			"testHookPolicy":     "STORE_ONLY_TEST_HOOKS",
			"forbiddenLabelKeys": []string{"protected.example/*"},
		}
		for _, op := range []string{"previewInstall", "install", "previewUpgrade", "previewServerSideUpgrade", "upgrade"} {
			in := maps.Clone(badReq)
			if op == "previewInstall" {
				in["mode"] = "HELM_CLUSTER_PREVIEW"
			}
			r := dispatchJSON(t, op, in)
			if r["ok"] != false || r["error"].(map[string]any)["code"] != "POLICY_VIOLATION" {
				t.Fatalf("%s must still reject forbidden rendered hook under STORE_ONLY_TEST_HOOKS, got: %v", op, r)
			}
		}
	})

	t.Run("allowModeChecksOnlyExecutingPhaseHooksLive", func(t *testing.T) {
		srv := startMockK8s(t, "v1.35.2", "1", "35", "")
		defer srv.server.Close()
		beforeUID := seedLiveProtected(srv)
		gp := map[string]any{"forbiddenLabelKeys": []string{"protected.example/*"}}

		// 1. Clean test hook does not execute during install/upgrade, so those succeed,
		//    while testRelease MUST reject before touching the protected live object.
		testChartReq := map[string]any{
			"connection":               srv.bearerConn(),
			"release":                  map[string]any{"namespace": "prod", "name": "app"},
			"chart":                    makeChart(t, cleanTestHook),
			"disableOpenApiValidation": true,
			"guardrails":               gp,
		}
		if r := dispatchJSON(t, "install", testChartReq); r["ok"] != true {
			t.Fatalf("install with non-executing test hook should succeed, got: %v", r)
		}
		testResp := dispatchJSON(t, "testRelease", map[string]any{
			"connection": srv.bearerConn(),
			"release":    map[string]any{"namespace": "prod", "name": "app"},
			"guardrails": gp,
		})
		if testResp["ok"] != false || testResp["error"].(map[string]any)["code"] != "POLICY_VIOLATION" ||
			testResp["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
			t.Fatalf("testRelease must reject live protected hook object, got: %v", testResp)
		}

		// 2. Clean pre-upgrade hook WILL execute during upgrade, so previewUpgrade,
		//    previewServerSideUpgrade, and upgrade MUST reject before touching live object.
		preUpgReq := map[string]any{
			"connection":               srv.bearerConn(),
			"release":                  map[string]any{"namespace": "prod", "name": "app"},
			"chart":                    makeChart(t, cleanPreUpgradeHook),
			"disableOpenApiValidation": true,
			"guardrails":               gp,
		}
		for _, op := range []string{"previewUpgrade", "previewServerSideUpgrade", "upgrade"} {
			r := dispatchJSON(t, op, preUpgReq)
			if r["ok"] != false || r["error"].(map[string]any)["code"] != "POLICY_VIOLATION" {
				t.Fatalf("%s must reject executing pre-upgrade hook targeting live protected object, got: %v", op, r)
			}
		}

		srv.mu.Lock()
		live := srv.objects["v1/configmaps/prod/saved-hook"]
		srv.mu.Unlock()
		if live == nil || live["metadata"].(map[string]any)["uid"] != beforeUID {
			t.Fatalf("live protected object was mutated: %v", live)
		}
	})
}

// P1-06 acceptance regression: SSA planSha256 must bind the effective hook-execution
// switch (accounting for both explicit disableHooks and guardrail STORE_ONLY_TEST_HOOKS),
// rejecting stale plans with PLAN_STALE / NOT_ATTEMPTED whenever policy drift flips hook
// execution state between preview and upgradeServerSide.
func TestSsaPlanBindsEffectiveHookExecution(t *testing.T) {
	dir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(dir, "templates"), 0700)
	for path, content := range map[string]string{
		"Chart.yaml":          "apiVersion: v2\nname: ssahookplan\nversion: 1.0.0\n",
		"templates/app.yaml":  "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: app-cm\n",
		"templates/hook.yaml": "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: saved-hook\n  annotations:\n    helm.sh/hook: pre-upgrade\n",
	} {
		_ = os.WriteFile(filepath.Join(dir, path), []byte(content), 0600)
	}
	pkg := dispatchJSON(t, "package", map[string]any{"chartPath": dir, "sourceDateEpochSeconds": 1700000000})
	if pkg["ok"] != true {
		t.Fatalf("package failed: %v", pkg)
	}
	chart := map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": pkg["result"].(map[string]any)["archiveBase64"]}

	for _, tc := range []struct {
		name           string
		initDisable    bool
		initPolicy     string
		execDisable    bool
		execPolicy     string
		dropGuardrails bool
		expectSuccess  bool
	}{
		{name: "unchangedStoreOnly", initPolicy: "STORE_ONLY_TEST_HOOKS", execPolicy: "STORE_ONLY_TEST_HOOKS", expectSuccess: true},
		{name: "explicitDisableToAllow", initDisable: true, initPolicy: "ALLOW", execDisable: false, execPolicy: "ALLOW", expectSuccess: false},
		{name: "storeOnlyToAllow", initPolicy: "STORE_ONLY_TEST_HOOKS", execPolicy: "ALLOW", expectSuccess: false},
		{name: "storeOnlyToNoGuardrails", initPolicy: "STORE_ONLY_TEST_HOOKS", dropGuardrails: true, expectSuccess: false},
		{name: "allowToStoreOnly", initPolicy: "ALLOW", execPolicy: "STORE_ONLY_TEST_HOOKS", expectSuccess: false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			srv := startMockK8s(t, "v1.35.2", "1", "35", "")
			defer srv.server.Close()
			var hookDeletes atomic.Int32
			srv.server.Config.Handler = http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if r.Method == "DELETE" && r.URL.Path == "/api/v1/namespaces/prod/configmaps/saved-hook" && r.URL.Query().Get("dryRun") == "" {
					hookDeletes.Add(1)
				}
				srv.serve(w, r)
			})
			identity := map[string]any{
				"connection": srv.bearerConn(),
				"release":    map[string]any{"namespace": "prod", "name": "app"},
			}
			insReq := maps.Clone(identity)
			insReq["chart"] = chart
			insReq["disableOpenApiValidation"] = true
			insReq["guardrails"] = map[string]any{"testHookPolicy": "STORE_ONLY_TEST_HOOKS"}
			if r := dispatchJSON(t, "install", insReq); r["ok"] != true {
				t.Fatalf("install failed: %v", r)
			}
			// Seed existing live object with the same name as the pre-upgrade hook (unlabeled).
			srv.mu.Lock()
			uid := srv.nextUID()
			srv.objects["v1/configmaps/prod/saved-hook"] = map[string]any{
				"apiVersion": "v1",
				"kind":       "ConfigMap",
				"metadata":   map[string]any{"name": "saved-hook", "namespace": "prod", "uid": uid},
			}
			srv.mu.Unlock()

			prevReq := maps.Clone(identity)
			prevReq["chart"] = chart
			prevReq["disableOpenApiValidation"] = true
			if tc.initDisable {
				prevReq["disableHooks"] = true
			}
			prevReq["guardrails"] = map[string]any{
				"testHookPolicy":     tc.initPolicy,
				"forbiddenLabelKeys": []string{"protected.example/*"},
			}
			beforeResp := dispatchJSON(t, "previewServerSideUpgrade", prevReq)
			if beforeResp["ok"] != true {
				t.Fatalf("initial SSA preview failed: %v", beforeResp)
			}
			beforePlan := beforeResp["result"].(map[string]any)["planSha256"].(string)

			execPrev := maps.Clone(identity)
			execPrev["chart"] = chart
			execPrev["disableOpenApiValidation"] = true
			if tc.execDisable {
				execPrev["disableHooks"] = true
			}
			if !tc.dropGuardrails {
				execPrev["guardrails"] = map[string]any{
					"testHookPolicy":     tc.execPolicy,
					"forbiddenLabelKeys": []string{"protected.example/*"},
				}
			}
			afterResp := dispatchJSON(t, "previewServerSideUpgrade", execPrev)
			if afterResp["ok"] != true {
				t.Fatalf("changed SSA preview failed: %v", afterResp)
			}
			afterPlan := afterResp["result"].(map[string]any)["planSha256"].(string)

			res := dispatchJSON(t, "upgradeServerSide", map[string]any{
				"preview":            execPrev,
				"expectedPlanSha256": beforePlan,
			})
			hist := dispatchJSON(t, "history", identity)["result"].(map[string]any)["releases"].([]any)
			srv.mu.Lock()
			live := srv.objects["v1/configmaps/prod/saved-hook"]
			sameUID := live != nil && live["metadata"].(map[string]any)["uid"] == uid
			srv.mu.Unlock()

			if tc.expectSuccess {
				if beforePlan != afterPlan || res["ok"] != true || !sameUID || hookDeletes.Load() != 0 || len(hist) != 2 {
					t.Fatalf("expected unchanged STORE_ONLY_TEST_HOOKS SSA upgrade to succeed: samePlan=%v ok=%v err=%v sameUID=%v del=%d rev=%d",
						beforePlan == afterPlan, res["ok"], res["error"], sameUID, hookDeletes.Load(), len(hist))
				}
				return
			}
			if beforePlan == afterPlan || res["ok"] != false ||
				res["error"].(map[string]any)["code"] != "PLAN_STALE" ||
				res["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" ||
				!sameUID || hookDeletes.Load() != 0 || len(hist) != 1 {
				t.Fatalf("expected PLAN_STALE/NOT_ATTEMPTED and untouched hook: samePlan=%v ok=%v err=%v sameUID=%v del=%d rev=%d",
					beforePlan == afterPlan, res["ok"], res["error"], sameUID, hookDeletes.Load(), len(hist))
			}
		})
	}
}

func TestGuardrailInstallUpgradePreflightOptions(t *testing.T) {
	srv := startMockK8s(t, "v1.35.0", "1", "35", "")
	defer srv.server.Close()

	chartV1 := buildInMemoryChart(t, "1.0.0", "")
	extraCm := `
apiVersion: v1
kind: ConfigMap
metadata:
  name: adopted-extra
data:
  owner: helm-v2
`
	chartV2 := buildInMemoryChart(t, "2.0.0", extraCm)

	// 1. P1-1: Install with guardrails, uninstall(keepHistory=true), then replace=true + guardrails must succeed.
	inst1 := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"disableOpenApiValidation": true,
		"guardrails":               map[string]any{"maxResources": 10},
	})
	if inst1["ok"] != true {
		t.Fatalf("initial guarded install failed: %v", inst1)
	}

	// Duplicate install with replace=false + guardrails must map to RELEASE_ALREADY_EXISTS (not POLICY_VIOLATION).
	dup := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"disableOpenApiValidation": true,
		"guardrails":               map[string]any{"maxResources": 10},
	})
	if dup["ok"] != false || dup["error"].(map[string]any)["code"] != "RELEASE_ALREADY_EXISTS" {
		t.Fatalf("expected RELEASE_ALREADY_EXISTS on guarded duplicate install, got: %v", dup)
	}

	uninst := dispatchJSON(t, "uninstall", map[string]any{
		"connection":  srv.bearerConn(),
		"release":     map[string]any{"namespace": "prod", "name": "app"},
		"keepHistory": true,
	})
	if uninst["ok"] != true {
		t.Fatalf("keepHistory uninstall failed: %v", uninst)
	}

	replaced := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"replace":                  true,
		"disableOpenApiValidation": true,
		"guardrails":               map[string]any{"maxResources": 10},
	})
	if replaced["ok"] != true {
		t.Fatalf("P1-1 regression: guarded install with replace=true failed: %v", replaced)
	}

	// 2. P1-1: Guarded install with takeOwnership=true adopting an existing unowned ConfigMap.
	srv.mu.Lock()
	srv.objects["v1/configmaps/prod/adopt-app-cfg"] = map[string]any{
		"apiVersion": "v1",
		"kind":       "ConfigMap",
		"metadata":   map[string]any{"name": "adopt-app-cfg", "namespace": "prod", "uid": "uid-preexisting"},
		"data":       map[string]any{"message": "external"},
	}
	srv.mu.Unlock()
	adopted := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "adopt-app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"takeOwnership":            true,
		"forceConflicts":           true,
		"disableOpenApiValidation": true,
		"guardrails":               map[string]any{"maxResources": 10},
	})
	if adopted["ok"] != true {
		t.Fatalf("P1-1 regression: guarded install with takeOwnership=true failed: %v", adopted)
	}

	// 3. P1-2: Guarded upgrade with takeOwnership=true + serverSideApply=TRUE adopting a new existing ConfigMap.
	srv.mu.Lock()
	srv.objects["v1/configmaps/prod/adopted-extra"] = map[string]any{
		"apiVersion": "v1",
		"kind":       "ConfigMap",
		"metadata":   map[string]any{"name": "adopted-extra", "namespace": "prod", "uid": "uid-extra"},
		"data":       map[string]any{"owner": "external"},
	}
	srv.mu.Unlock()
	upg := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "adopt-app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV2},
		"serverSideApply":          "TRUE",
		"takeOwnership":            true,
		"forceConflicts":           true,
		"disableOpenApiValidation": true,
		"guardrails":               map[string]any{"maxResources": 10},
	})
	if upg["ok"] != true {
		t.Fatalf("P1-2 regression: guarded upgrade with takeOwnership=true + SSA failed: %v", upg)
	}
}
