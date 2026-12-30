// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"compress/gzip"
	"crypto"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/ProtonMail/go-crypto/openpgp"
	"github.com/ProtonMail/go-crypto/openpgp/armor"
	pgpecdsa "github.com/ProtonMail/go-crypto/openpgp/ecdsa"
	"github.com/ProtonMail/go-crypto/openpgp/ed25519"
	"github.com/ProtonMail/go-crypto/openpgp/ed448"
	"github.com/ProtonMail/go-crypto/openpgp/eddsa"
	"github.com/ProtonMail/go-crypto/openpgp/packet"
	"github.com/opencontainers/go-digest"
	spec "github.com/opencontainers/image-spec/specs-go/v1"
	"helm.sh/helm/v4/pkg/registry"
)

// Tests ALL Classic Repo P1 fixes:
// - large index.yaml (>8,000 chart versions, proving 200k byte-char YAML budget bug is fixed!)
// - Content-Encoding: gzip response
// - 302 redirect to a separate CDN origin WITHOUT forwarding Authorization header
// - same-origin chart outside baseUrl path prefix (/chartrepo/proj/index.yaml -> /charts/*.tgz)
// - relative ./charts/... URL normalization
// - custom vendor extension fields tolerated in index.yaml
func TestClassicRepositoryRealWorldFixes(t *testing.T) {
	chartB64 := buildInMemoryChart(t, "1.0.0", "")
	chartBytes, _ := base64.StdEncoding.DecodeString(chartB64)
	chartSHA := sha256Hex(chartBytes)

	cdnSawAuth := false
	cdn := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "" {
			cdnSawAuth = true
		}
		w.Header().Set("Content-Type", "application/gzip")
		_, _ = w.Write(chartBytes)
	}))
	defer cdn.Close()

	// Build a large index with 8,500 chart entries + custom vendor field + ./ relative URL + redirect URL!
	var idxBuf strings.Builder
	idxBuf.WriteString("apiVersion: v1\ncustomVendorField: ok\nentries:\n  webapp:\n")
	idxBuf.WriteString(fmt.Sprintf("  - name: webapp\n    version: 1.0.0\n    digest: %s\n    urls:\n    - /charts/redirect-webapp.tgz\n", chartSHA))
	idxBuf.WriteString("  bulk:\n")
	for i := 1; i <= 8500; i++ {
		idxBuf.WriteString(fmt.Sprintf("  - name: bulk\n    version: 0.0.%d\n    created: '2026-01-01T00:00:00Z'\n    urls:\n    - ./charts/bulk-0.0.%d.tgz\n", i, i))
	}
	var gzIdx bytes.Buffer
	gw := gzip.NewWriter(&gzIdx)
	_, _ = gw.Write([]byte(idxBuf.String()))
	_ = gw.Close()

	repoSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer repo-secret" {
			w.WriteHeader(401)
			return
		}
		switch r.URL.Path {
		case "/chartrepo/proj/index.yaml":
			w.Header().Set("Content-Type", "application/x-yaml")
			w.Header().Set("Content-Encoding", "gzip")
			_, _ = w.Write(gzIdx.Bytes())
		case "/charts/redirect-webapp.tgz":
			http.Redirect(w, r, cdn.URL+"/blobs/webapp-1.0.0.tgz", http.StatusFound)
		default:
			http.NotFound(w, r)
		}
	}))
	defer repoSrv.Close()

	conn := map[string]any{
		"baseUrl":                repoSrv.URL + "/chartrepo/proj",
		"allowInsecureHttp":      true,
		"allowedArtifactOrigins": []string{cdn.URL},
		"auth":                   map[string]any{"type": "BEARER", "token": "repo-secret"},
	}

	searchResp := dispatchJSON(t, "searchRepositoryCharts", map[string]any{
		"connection":  conn,
		"query":       "bulk",
		"versionMode": "ALL_VERSIONS",
		"limit":       5,
	})
	if searchResp["ok"] != true {
		t.Fatalf("large gzipped index search failed: %v", searchResp)
	}
	if int(searchResp["result"].(map[string]any)["total"].(float64)) != 8500 {
		t.Fatalf("expected 8500 versions, got: %v", searchResp["result"])
	}

	pullResp := dispatchJSON(t, "pullRepositoryChart", map[string]any{
		"connection":          conn,
		"chartName":           "webapp",
		"version":             "1.0.0",
		"expectedChartSha256": chartSHA,
	})
	if pullResp["ok"] != true {
		t.Fatalf("pull through same-origin /charts/ -> 302 CDN redirect failed: %v", pullResp)
	}
	if cdnSawAuth {
		t.Fatal("SECURITY BUG: Authorization header leaked to cross-origin CDN redirect!")
	}
}

// Tests ALL OCI P0/P1 fixes:
// 1. Public-read / private-write registry (anonymous HEAD=404, POST /blobs/uploads/ returns 401 Bearer challenge -> succeeds!)
// 2. GCR/GAR-style /v2/token auth realm!
// 3. 307 blob redirect to separate storage origin (stripping Authorization header!)
// 4. Pushing & pulling OCI provenance layer (returned intact, NOT discarded!)
// 5. allowTagOverwrite=false rejects overwriting existing tag with CONFLICT + NOT_ATTEMPTED!
func TestOCIRealWorldFixesAndProvenanceRoundtrip(t *testing.T) {
	chartB64 := buildInMemoryChart(t, "1.0.0", "")
	provBytes := []byte("-----BEGIN PGP SIGNED MESSAGE-----\nsynthetic-prov\n")
	provB64 := base64.StdEncoding.EncodeToString(provBytes)

	var mu sync.Mutex
	blobs := map[string][]byte{}
	manifests := map[string][]byte{}
	tags := map[string]string{}
	blobCDNSawAuth := false

	blobCDN := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "" {
			blobCDNSawAuth = true
		}
		dgst := strings.TrimPrefix(r.URL.Path, "/cdn-blobs/")
		mu.Lock()
		data, ok := blobs[dgst]
		mu.Unlock()
		if !ok {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "application/octet-stream")
		_, _ = w.Write(data)
	}))
	defer blobCDN.Close()

	var regSrv *httptest.Server
	regSrv = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// GCR/GAR style /v2/token endpoint!
		if r.URL.Path == "/v2/token" {
			u, p, ok := r.BasicAuth()
			if !ok || u != "ci-user" || p != "ci-pass" {
				w.WriteHeader(401)
				return
			}
			writeJSON(w, 200, map[string]any{"token": "issued-push-token"})
			return
		}
		const prefix = "/v2/org/webapp/"
		if !strings.HasPrefix(r.URL.Path, prefix) {
			http.NotFound(w, r)
			return
		}
		route := strings.TrimPrefix(r.URL.Path, prefix)
		// Public-read / private-write: writes require Bearer token!
		if r.Method == http.MethodPost || r.Method == http.MethodPut {
			if r.Header.Get("Authorization") != "Bearer issued-push-token" {
				w.Header().Set("Www-Authenticate", fmt.Sprintf(`Bearer realm="%s/v2/token",service="reg",scope="repository:org/webapp:pull,push"`, regSrv.URL))
				w.WriteHeader(401)
				return
			}
		}
		mu.Lock()
		defer mu.Unlock()
		switch {
		case r.Method == http.MethodPost && route == "blobs/uploads/":
			// Nested upload session ID (with '/') to verify nested path support!
			w.Header().Set("Location", prefix+"blobs/uploads/sess/abc-123")
			w.WriteHeader(202)
		case r.Method == http.MethodPut && strings.HasPrefix(route, "blobs/uploads/"):
			data, _ := io.ReadAll(r.Body)
			dgst := r.URL.Query().Get("digest")
			blobs[dgst] = data
			w.Header().Set("Docker-Content-Digest", dgst)
			w.WriteHeader(201)
		case r.Method == http.MethodPut && strings.HasPrefix(route, "manifests/"):
			tag := strings.TrimPrefix(route, "manifests/")
			data, _ := io.ReadAll(r.Body)
			dgst := "sha256:" + sha256Hex(data)
			manifests[dgst] = data
			tags[tag] = dgst
			w.Header().Set("Docker-Content-Digest", dgst)
			w.WriteHeader(201)
		case (r.Method == http.MethodGet || r.Method == http.MethodHead) && strings.HasPrefix(route, "manifests/"):
			ref := strings.TrimPrefix(route, "manifests/")
			dgst, ok := tags[ref]
			if !ok {
				dgst = ref
			}
			data, exists := manifests[dgst]
			if !exists {
				http.NotFound(w, r)
				return
			}
			w.Header().Set("Content-Type", "application/vnd.oci.image.manifest.v1+json")
			w.Header().Set("Docker-Content-Digest", dgst)
			w.Header().Set("Content-Length", fmt.Sprintf("%d", len(data)))
			if r.Method == http.MethodGet {
				_, _ = w.Write(data)
			}
		case r.Method == http.MethodGet && strings.HasPrefix(route, "blobs/"):
			dgst := strings.TrimPrefix(route, "blobs/")
			// 307 redirect to separate blob CDN!
			http.Redirect(w, r, blobCDN.URL+"/cdn-blobs/"+dgst, http.StatusTemporaryRedirect)
		case r.Method == http.MethodGet && route == "tags/list":
			list := make([]string, 0, len(tags))
			for k := range tags {
				list = append(list, k)
			}
			writeJSON(w, 200, map[string]any{"name": "org/webapp", "tags": list})
		default:
			http.NotFound(w, r)
		}
	}))
	defer regSrv.Close()

	ociConn := map[string]any{
		"registryUrl":       regSrv.URL,
		"repository":        "org/webapp",
		"allowInsecureHttp": true,
		"auth":              map[string]any{"type": "BASIC", "username": "ci-user", "password": "ci-pass"},
	}

	// 1. Push to public-read / private-write registry WITH provenance layer!
	pushResp := dispatchJSON(t, "pushOciChart", map[string]any{
		"connection":        ociConn,
		"chart":             map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"allowTagOverwrite": false,
		"provenanceBase64":  provB64,
	})
	if pushResp["ok"] != true {
		t.Fatalf("pushOciChart to public-read/private-write registry failed: %v", pushResp)
	}
	pushRes := pushResp["result"].(map[string]any)
	if pushRes["provenancePushed"] != true {
		t.Fatalf("expected provenancePushed=true: %v", pushRes)
	}

	// 2. Second push with allowTagOverwrite=false must fail preflight with CONFLICT + NOT_ATTEMPTED!
	dupPush := dispatchJSON(t, "pushOciChart", map[string]any{
		"connection":        ociConn,
		"chart":             map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"allowTagOverwrite": false,
	})
	if dupPush["ok"] != false || dupPush["error"].(map[string]any)["code"] != "CONFLICT" || dupPush["error"].(map[string]any)["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("expected CONFLICT/NOT_ATTEMPTED on allowTagOverwrite=false, got: %v", dupPush)
	}

	// 3. Pull via 307 blob redirect -> returns BOTH chart archive AND provenance bytes!
	pullResp := dispatchJSON(t, "pullOciChart", map[string]any{
		"connection": ociConn,
		"selector":   map[string]any{"kind": "VERSION_CONSTRAINT", "value": "^1.0.0"},
	})
	if pullResp["ok"] != true {
		t.Fatalf("pullOciChart via 307 redirect failed: %v", pullResp)
	}
	pullRes := pullResp["result"].(map[string]any)
	if pullRes["provenanceBase64"] != provB64 {
		t.Fatalf("expected provenance bytes returned verbatim, got: %v", pullRes["provenanceBase64"])
	}
	if blobCDNSawAuth {
		t.Fatal("SECURITY BUG: Authorization header leaked to 307 OCI blob CDN!")
	}

	// 4. listOciTags
	tagsResp := dispatchJSON(t, "listOciTags", map[string]any{"connection": ociConn})
	if tagsResp["ok"] != true || len(tagsResp["result"].(map[string]any)["tags"].([]any)) != 1 {
		t.Fatalf("listOciTags failed: %v", tagsResp)
	}
}

// Tests offline OCI dependencies (`repository: oci://...`) with in-memory ARCHIVE_BYTES!
func TestOfflineOCIDependencies(t *testing.T) {
	subB64 := buildInMemoryChart(t, "1.2.0", "")

	parentDir := t.TempDir()
	_ = os.WriteFile(filepath.Join(parentDir, "Chart.yaml"), []byte(
		"apiVersion: v2\nname: umbrella\nversion: 0.1.0\ndependencies:\n- name: webapp\n  version: '^1.0.0'\n  repository: oci://registry.example.invalid/charts\n",
	), 0600)

	// updateDependencies offline with oci:// dependency!
	updResp := dispatchJSON(t, "updateDependencies", map[string]any{
		"source": map[string]any{"type": "DIRECTORY", "path": parentDir},
		"artifacts": []map[string]any{
			{"chart": map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": subB64}, "repository": "oci://registry.example.invalid/charts"},
		},
	})
	if updResp["ok"] != true {
		t.Fatalf("offline updateDependencies with oci:// failed: %v", updResp)
	}
	updRes := updResp["result"].(map[string]any)
	lockYAML := updRes["lockYaml"].(string)
	if !strings.Contains(lockYAML, "oci://registry.example.invalid/charts") {
		t.Fatalf("Chart.lock did not preserve canonical oci:// repository: %s", lockYAML)
	}

	// Write Chart.lock and run buildLockedDependencies!
	_ = os.WriteFile(filepath.Join(parentDir, "Chart.lock"), []byte(lockYAML), 0600)
	bldResp := dispatchJSON(t, "buildLockedDependencies", map[string]any{
		"source":             map[string]any{"type": "DIRECTORY", "path": parentDir},
		"expectedLockSha256": updRes["lockSha256"],
		"artifacts": []map[string]any{
			{"chart": map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": subB64}, "repository": "oci://registry.example.invalid/charts"},
		},
	})
	if bldResp["ok"] != true {
		t.Fatalf("offline buildLockedDependencies with oci:// failed: %v", bldResp)
	}

	// listDependencies on the assembled archive reports vendored OK!
	listResp := dispatchJSON(t, "listDependencies", map[string]any{
		"source": map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": bldResp["result"].(map[string]any)["archive"].(map[string]any)["archiveBase64"]},
	})
	if listResp["ok"] != true {
		t.Fatalf("listDependencies failed: %v", listResp)
	}
	deps := listResp["result"].(map[string]any)["dependencies"].([]any)
	if len(deps) != 1 || deps[0].(map[string]any)["status"] != "OK" {
		t.Fatalf("expected dependency status OK, got: %v", deps)
	}
}

// Tests OpenPGP signing subkey + offline GNU dummy primary key (standard production GPG workflow)!
func TestProvenanceSigningSubkeyAndDummyPrimary(t *testing.T) {
	cfg := &packet.Config{
		Algorithm:   packet.PubKeyAlgoEdDSA,
		DefaultHash: crypto.SHA256,
		Time:        func() time.Time { return time.Now().Add(-time.Minute).UTC() },
	}
	entity, err := openpgp.NewEntity("Release Bot", "subkey-test", "bot@example.invalid", cfg)
	if err != nil {
		t.Fatal(err)
	}
	// Mark primary Certify-only (FlagSign=false) and add a dedicated Signing subkey!
	entity.PrimaryIdentity().SelfSignature.FlagsValid = true
	entity.PrimaryIdentity().SelfSignature.FlagCertify = true
	entity.PrimaryIdentity().SelfSignature.FlagSign = false
	if err := entity.AddSigningSubkey(cfg); err != nil {
		t.Fatal(err)
	}
	// Re-sign identity with certify-only flags so serialized certificate carries them.
	if err := entity.PrimaryIdentity().SelfSignature.SignUserId(
		entity.PrimaryIdentity().UserId.Id, entity.PrimaryKey, entity.PrivateKey, cfg,
	); err != nil {
		t.Fatal(err)
	}
	if err := entity.PrivateKey.Encrypt([]byte("test-pass")); err != nil {
		t.Fatal(err)
	}
	for i := range entity.Subkeys {
		if entity.Subkeys[i].PrivateKey != nil {
			if err := entity.Subkeys[i].PrivateKey.Encrypt([]byte("test-pass")); err != nil {
				t.Fatal(err)
			}
		}
	}

	var privBuf, pubBuf bytes.Buffer
	aw, _ := armor.Encode(&privBuf, openpgp.PrivateKeyType, nil)
	if err := entity.SerializePrivateWithoutSigning(aw, cfg); err != nil {
		t.Fatal(err)
	}
	_ = aw.Close()
	pw, _ := armor.Encode(&pubBuf, openpgp.PublicKeyType, nil)
	if err := entity.Serialize(pw); err != nil {
		t.Fatal(err)
	}
	_ = pw.Close()

	primaryFP := strings.ToUpper(hex.EncodeToString(entity.PrimaryKey.Fingerprint))
	chartB64 := buildInMemoryChart(t, "1.0.0", "")
	passFile := filepath.Join(t.TempDir(), "pass.txt")
	// Include trailing CRLF to verify automatic passphrase newline trimming!
	_ = os.WriteFile(passFile, []byte("test-pass\r\n"), 0600)

	signResp := dispatchJSON(t, "signChart", map[string]any{
		"chart":                     map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"expectedFileName":          "webapp-1.0.0.tgz",
		"privateKeyBase64":          base64.StdEncoding.EncodeToString(privBuf.Bytes()),
		"passphraseFile":            passFile,
		"expectedSignerFingerprint": primaryFP,
	})
	if signResp["ok"] != true {
		t.Fatalf("signChart with dummy primary + signing subkey failed: %v", signResp)
	}
	signRes := signResp["result"].(map[string]any)
	if signRes["primaryFingerprint"] != primaryFP || signRes["signingFingerprint"] == primaryFP {
		t.Fatalf("expected signing subkey fingerprint distinct from primary: %v", signRes)
	}

	// Verify with public certificate!
	verifyResp := dispatchJSON(t, "verifyProvenance", map[string]any{
		"chart":                     map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"expectedFileName":          "webapp-1.0.0.tgz",
		"provenanceBase64":          signRes["provenanceBase64"],
		"publicKeyBase64":           base64.StdEncoding.EncodeToString(pubBuf.Bytes()),
		"expectedSignerFingerprint": primaryFP,
	})
	if verifyResp["ok"] != true || verifyResp["result"].(map[string]any)["verified"] != true {
		t.Fatalf("verifyProvenance with subkey failed: %v", verifyResp)
	}
}

func TestOciTagReadDeniedAndMetadataLimit(t *testing.T) {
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

func TestOciChartAnnotationsCreationTimeAndReferrers(t *testing.T) {
	chartDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(chartDir, "templates"), 0700)
	_ = os.WriteFile(filepath.Join(chartDir, "Chart.yaml"), []byte(
		"apiVersion: v2\nname: richapp\nversion: 1.2.3\nappVersion: 4.5.6\n"+
			"description: Rich annotated chart\nhome: https://example.com/richapp\n"+
			"sources:\n- https://github.com/example/richapp\n"+
			"maintainers:\n- name: Alice\n  email: alice@example.com\n- name: Bob\n"+
			"annotations:\n  chart.example.com/tier: core\n  custom.override/key: from-chart\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "templates", "cm.yaml"), []byte(
		"apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-cm\ndata:\n  ok: \"1\"\n",
	), 0600)
	pkgResp := dispatchJSON(t, "package", map[string]any{"chartPath": chartDir, "sourceDateEpochSeconds": 1700000000})
	if pkgResp["ok"] != true {
		t.Fatalf("package failed: %v", pkgResp)
	}
	chartB64 := pkgResp["result"].(map[string]any)["archiveBase64"].(string)

	runAgainstRegistry := func(t *testing.T, nativeReferrersAPI bool) {
		t.Helper()
		var mu sync.Mutex
		blobs := map[string][]byte{}
		manifests := map[string][]byte{}
		tags := map[string]string{}
		referrersBySubject := map[string][]spec.Descriptor{}

		srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			const prefix = "/v2/org/richapp/"
			if !strings.HasPrefix(r.URL.Path, prefix) {
				http.NotFound(w, r)
				return
			}
			route := strings.TrimPrefix(r.URL.Path, prefix)
			mu.Lock()
			defer mu.Unlock()
			switch {
			case r.Method == http.MethodPost && route == "blobs/uploads/":
				w.Header().Set("Location", prefix+"blobs/uploads/u1")
				w.WriteHeader(202)
			case r.Method == http.MethodPut && strings.HasPrefix(route, "blobs/uploads/"):
				data, _ := io.ReadAll(r.Body)
				dgst := r.URL.Query().Get("digest")
				blobs[dgst] = data
				w.Header().Set("Docker-Content-Digest", dgst)
				w.WriteHeader(201)
			case r.Method == http.MethodPut && strings.HasPrefix(route, "manifests/"):
				ref := strings.TrimPrefix(route, "manifests/")
				data, _ := io.ReadAll(r.Body)
				dgst := "sha256:" + sha256Hex(data)
				manifests[dgst] = data
				if !strings.HasPrefix(ref, "sha256:") {
					tags[ref] = dgst
				}
				var m spec.Manifest
				if err := json.Unmarshal(data, &m); err == nil && m.Subject != nil {
					subDgst := m.Subject.Digest.String()
					desc := spec.Descriptor{
						MediaType:    spec.MediaTypeImageManifest,
						Digest:       spec.Descriptor{}.Digest,
						Size:         int64(len(data)),
						ArtifactType: m.ArtifactType,
						Annotations:  m.Annotations,
					}
					_ = json.Unmarshal([]byte(`"`+dgst+`"`), &desc.Digest)
					referrersBySubject[subDgst] = append(referrersBySubject[subDgst], desc)
					if !nativeReferrersAPI {
						// Also materialize OCI 1.1 tag-schema index at sha256-<hex>
						idx := spec.Index{
							MediaType: spec.MediaTypeImageIndex,
							Manifests: referrersBySubject[subDgst],
						}
						idx.SchemaVersion = 2
						idxBytes, _ := json.Marshal(idx)
						idxDgst := "sha256:" + sha256Hex(idxBytes)
						manifests[idxDgst] = idxBytes
						tags[strings.Replace(subDgst, ":", "-", 1)] = idxDgst
					}
				}
				w.Header().Set("Docker-Content-Digest", dgst)
				w.WriteHeader(201)
			case (r.Method == http.MethodGet || r.Method == http.MethodHead) && strings.HasPrefix(route, "manifests/"):
				ref := strings.TrimPrefix(route, "manifests/")
				dgst, ok := tags[ref]
				if !ok {
					dgst = ref
				}
				data, exists := manifests[dgst]
				if !exists {
					http.NotFound(w, r)
					return
				}
				ct := spec.MediaTypeImageManifest
				if strings.Contains(string(data), `"manifests"`) {
					ct = spec.MediaTypeImageIndex
				}
				w.Header().Set("Content-Type", ct)
				w.Header().Set("Docker-Content-Digest", dgst)
				w.Header().Set("Content-Length", fmt.Sprintf("%d", len(data)))
				if r.Method == http.MethodGet {
					_, _ = w.Write(data)
				}
			case r.Method == http.MethodGet && strings.HasPrefix(route, "blobs/"):
				dgst := strings.TrimPrefix(route, "blobs/")
				data, ok := blobs[dgst]
				if !ok {
					http.NotFound(w, r)
					return
				}
				w.Header().Set("Content-Type", "application/octet-stream")
				_, _ = w.Write(data)
			case r.Method == http.MethodGet && strings.HasPrefix(route, "referrers/"):
				if !nativeReferrersAPI {
					http.NotFound(w, r)
					return
				}
				subDgst := strings.TrimPrefix(route, "referrers/")
				filterType := r.URL.Query().Get("artifactType")
				list := referrersBySubject[subDgst]
				filtered := make([]spec.Descriptor, 0, len(list))
				for _, d := range list {
					if filterType == "" || d.ArtifactType == filterType {
						filtered = append(filtered, d)
					}
				}
				idx := spec.Index{
					MediaType: spec.MediaTypeImageIndex,
					Manifests: filtered,
				}
				idx.SchemaVersion = 2
				if filterType != "" {
					w.Header().Set("OCI-Filters-Applied", "artifactType")
				}
				w.Header().Set("Content-Type", spec.MediaTypeImageIndex)
				_ = json.NewEncoder(w).Encode(idx)
			default:
				http.NotFound(w, r)
			}
		}))
		defer srv.Close()

		ociConn := map[string]any{
			"registryUrl":       srv.URL,
			"repository":        "org/richapp",
			"allowInsecureHttp": true,
		}

		// Reject overriding immutable org.opencontainers.image.title
		badTitle := dispatchJSON(t, "pushOciChart", map[string]any{
			"connection":  ociConn,
			"chart":       map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
			"annotations": map[string]string{"org.opencontainers.image.title": "spoofed"},
		})
		if badTitle["ok"] != false || badTitle["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
			t.Fatalf("expected INVALID_REQUEST on title override, got: %v", badTitle)
		}

		// Reject control chars in annotation key
		badCtrl := dispatchJSON(t, "pushOciChart", map[string]any{
			"connection":  ociConn,
			"chart":       map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
			"annotations": map[string]string{"bad\nkey": "v"},
		})
		if badCtrl["ok"] != false || badCtrl["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
			t.Fatalf("expected INVALID_REQUEST on control char annotation key, got: %v", badCtrl)
		}

		// Push chart with custom annotations + deterministic creationTime
		push1 := dispatchJSON(t, "pushOciChart", map[string]any{
			"connection":   ociConn,
			"chart":        map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
			"creationTime": "2026-12-30T00:00:00Z",
			"annotations": map[string]string{
				"org.opencontainers.image.revision": "abc1234",
				"custom.override/key":               "from-request",
			},
		})
		if push1["ok"] != true {
			t.Fatalf("pushOciChart with annotations failed: %v", push1)
		}
		chartDigest := push1["result"].(map[string]any)["manifestDigest"].(string)

		// Repush with allowTagOverwrite + same creationTime -> identical manifestDigest!
		push2 := dispatchJSON(t, "pushOciChart", map[string]any{
			"connection":        ociConn,
			"chart":             map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
			"allowTagOverwrite": true,
			"creationTime":      "2026-12-30T00:00:00Z",
			"annotations": map[string]string{
				"org.opencontainers.image.revision": "abc1234",
				"custom.override/key":               "from-request",
			},
		})
		if push2["ok"] != true || push2["result"].(map[string]any)["manifestDigest"] != chartDigest {
			t.Fatalf("expected deterministic manifestDigest with creationTime, got %v vs %s", push2, chartDigest)
		}

		// Resolve returns all merged OCI annotations
		resResp := dispatchJSON(t, "resolveOciChart", map[string]any{
			"connection": ociConn,
			"selector":   map[string]any{"kind": "TAG", "value": "1.2.3"},
		})
		if resResp["ok"] != true {
			t.Fatalf("resolveOciChart failed: %v", resResp)
		}
		ann := resResp["result"].(map[string]any)["annotations"].(map[string]any)
		expectedAnns := map[string]string{
			"org.opencontainers.image.title":       "richapp",
			"org.opencontainers.image.version":     "1.2.3",
			"org.opencontainers.image.description": "Rich annotated chart",
			"org.opencontainers.image.url":         "https://example.com/richapp",
			"org.opencontainers.image.source":      "https://github.com/example/richapp",
			"org.opencontainers.image.authors":     "Alice (alice@example.com), Bob",
			"org.opencontainers.image.created":     "2026-12-30T00:00:00Z",
			"org.opencontainers.image.revision":    "abc1234",
			"chart.example.com/tier":               "core",
			"custom.override/key":                  "from-request",
		}
		for k, want := range expectedAnns {
			if got := ann[k]; got != want {
				t.Fatalf("annotation %s mismatch: got %v, want %q (all=%v)", k, got, want, ann)
			}
		}

		// Push tagless SBOM referrer attached to chartDigest
		sbomPayload := []byte(`{"spdxVersion":"SPDX-2.3","name":"richapp"}`)
		sbomPush := dispatchJSON(t, "pushOciArtifact", map[string]any{
			"connection":    ociConn,
			"subjectDigest": chartDigest,
			"artifactType":  "application/vnd.spdx+json",
			"payloadBase64": base64.StdEncoding.EncodeToString(sbomPayload),
			"annotations":   map[string]string{"sbom.tool": "syft"},
		})
		if sbomPush["ok"] != true {
			t.Fatalf("tagless pushOciArtifact referrer failed: %v", sbomPush)
		}
		sbomRes := sbomPush["result"].(map[string]any)
		sbomDigest := sbomRes["manifestDigest"].(string)
		if sbomRes["subjectDigest"] != chartDigest {
			t.Fatalf("expected subjectDigest %s, got %v", chartDigest, sbomRes)
		}

		// Push second tagged attestation referrer
		sigPush := dispatchJSON(t, "pushOciArtifact", map[string]any{
			"connection":    ociConn,
			"tag":           "sig-1.2.3",
			"subjectDigest": chartDigest,
			"artifactType":  "application/vnd.example.signature+json",
			"payloadBase64": base64.StdEncoding.EncodeToString([]byte(`{"sig":"ok"}`)),
		})
		if sigPush["ok"] != true {
			t.Fatalf("tagged pushOciArtifact referrer failed: %v", sigPush)
		}

		// pullOciArtifact by digest returns subjectDigest
		pulledSbom := dispatchJSON(t, "pullOciArtifact", map[string]any{
			"connection": ociConn,
			"reference":  sbomDigest,
		})
		if pulledSbom["ok"] != true || pulledSbom["result"].(map[string]any)["subjectDigest"] != chartDigest {
			t.Fatalf("pullOciArtifact did not return subjectDigest: %v", pulledSbom)
		}

		// listOciReferrers (all)
		allRefs := dispatchJSON(t, "listOciReferrers", map[string]any{
			"connection":    ociConn,
			"subjectDigest": chartDigest,
		})
		if allRefs["ok"] != true {
			t.Fatalf("listOciReferrers failed: %v", allRefs)
		}
		refList := allRefs["result"].(map[string]any)["referrers"].([]any)
		if len(refList) != 2 {
			t.Fatalf("expected 2 referrers, got %d: %v", len(refList), refList)
		}

		// listOciReferrers filtered by artifactType
		filteredRefs := dispatchJSON(t, "listOciReferrers", map[string]any{
			"connection":    ociConn,
			"subjectDigest": chartDigest,
			"artifactType":  "application/vnd.spdx+json",
		})
		if filteredRefs["ok"] != true {
			t.Fatalf("filtered listOciReferrers failed: %v", filteredRefs)
		}
		fList := filteredRefs["result"].(map[string]any)["referrers"].([]any)
		if len(fList) != 1 || fList[0].(map[string]any)["digest"] != sbomDigest {
			t.Fatalf("expected single SPDX referrer %s, got: %v", sbomDigest, fList)
		}

		// listOciReferrers with limit=1
		limitedRefs := dispatchJSON(t, "listOciReferrers", map[string]any{
			"connection":    ociConn,
			"subjectDigest": chartDigest,
			"limit":         1,
		})
		if limitedRefs["ok"] != true || len(limitedRefs["result"].(map[string]any)["referrers"].([]any)) != 1 {
			t.Fatalf("expected limit=1 to cap referrers: %v", limitedRefs)
		}
	}

	t.Run("NativeOCI11ReferrersAPI", func(t *testing.T) { runAgainstRegistry(t, true) })
	t.Run("TagSchemaFallback", func(t *testing.T) { runAgainstRegistry(t, false) })
}

func TestOpenPgpMultiBlockArmoredKeyringAndKeybox(t *testing.T) {
	cfg := &packet.Config{
		Algorithm:   packet.PubKeyAlgoEdDSA,
		DefaultHash: crypto.SHA256,
		Time:        func() time.Time { return time.Now().Add(-time.Minute).UTC() },
	}
	entA, err := openpgp.NewEntity("Key A", "unused", "a@example.invalid", cfg)
	if err != nil {
		t.Fatal(err)
	}
	entB, err := openpgp.NewEntity("Release Signer B", "prod", "b@example.invalid", cfg)
	if err != nil {
		t.Fatal(err)
	}

	var privB, pubA, pubB, rawPubB bytes.Buffer
	aw, _ := armor.Encode(&privB, openpgp.PrivateKeyType, nil)
	_ = entB.SerializePrivateWithoutSigning(aw, cfg)
	_ = aw.Close()

	pwA, _ := armor.Encode(&pubA, openpgp.PublicKeyType, nil)
	_ = entA.Serialize(pwA)
	_ = pwA.Close()

	pwB, _ := armor.Encode(&pubB, openpgp.PublicKeyType, nil)
	_ = entB.Serialize(pwB)
	_ = pwB.Close()

	_ = entB.Serialize(&rawPubB)

	chartB64 := buildInMemoryChart(t, "1.0.0", "")
	signResp := dispatchJSON(t, "signChart", map[string]any{
		"chart":            map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"expectedFileName": "webapp-1.0.0.tgz",
		"privateKeyBase64": base64.StdEncoding.EncodeToString(privB.Bytes()),
	})
	if signResp["ok"] != true {
		t.Fatalf("signChart failed: %v", signResp)
	}
	provB64 := signResp["result"].(map[string]any)["provenanceBase64"].(string)
	fpB := strings.ToUpper(hex.EncodeToString(entB.PrimaryKey.Fingerprint))

	// 1. Concatenated multi-block ASCII-armored keyring (A then B)
	multiArmored := append(append([]byte{}, pubA.Bytes()...), '\n')
	multiArmored = append(multiArmored, pubB.Bytes()...)
	vMulti := dispatchJSON(t, "verifyProvenance", map[string]any{
		"chart":                     map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"expectedFileName":          "webapp-1.0.0.tgz",
		"provenanceBase64":          provB64,
		"publicKeyBase64":           base64.StdEncoding.EncodeToString(multiArmored),
		"expectedSignerFingerprint": fpB,
	})
	if vMulti["ok"] != true {
		t.Fatalf("multi-block ASCII armored keyring verification failed: %v", vMulti)
	}
	ids := vMulti["result"].(map[string]any)["signerIdentities"].([]any)
	if len(ids) == 0 || !strings.Contains(ids[0].(string), "Release Signer B") {
		t.Fatalf("expected signerIdentities with Release Signer B, got: %v", ids)
	}

	// 2. Synthetic GnuPG 2.1+ .kbx keybox containing header blob + OpenPGP blob for B
	var kbx bytes.Buffer
	// Header blob (32 bytes): len=32, type=1, ver=1, flags=0, magic="KBXf", rest zero
	hdr := make([]byte, 32)
	binary.BigEndian.PutUint32(hdr[0:4], 32)
	hdr[4] = 1
	hdr[5] = 1
	copy(hdr[8:12], "KBXf")
	kbx.Write(hdr)

	// OpenPGP blob (type=2, ver=1): 20-byte fixed header + 0 keys/uids/sigs + raw OpenPGP keyblock + 20-byte checksum
	keyblock := rawPubB.Bytes()
	keyblockOffset := uint32(20)
	blobLen := keyblockOffset + uint32(len(keyblock)) + 20
	blob := make([]byte, blobLen)
	binary.BigEndian.PutUint32(blob[0:4], blobLen)
	blob[4] = 2 // OpenPGP blob type
	blob[5] = 1 // version 1
	binary.BigEndian.PutUint32(blob[8:12], keyblockOffset)
	binary.BigEndian.PutUint32(blob[12:16], uint32(len(keyblock)))
	copy(blob[keyblockOffset:keyblockOffset+uint32(len(keyblock))], keyblock)
	kbx.Write(blob)

	vKbx := dispatchJSON(t, "verifyProvenance", map[string]any{
		"chart":                     map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"expectedFileName":          "webapp-1.0.0.tgz",
		"provenanceBase64":          provB64,
		"publicKeyBase64":           base64.StdEncoding.EncodeToString(kbx.Bytes()),
		"expectedSignerFingerprint": fpB,
	})
	if vKbx["ok"] != true {
		t.Fatalf("keybox (.kbx) verification failed: %v", vKbx)
	}
	kbxIds := vKbx["result"].(map[string]any)["signerIdentities"].([]any)
	if len(kbxIds) == 0 || !strings.Contains(kbxIds[0].(string), "Release Signer B") {
		t.Fatalf("expected signerIdentities from keybox, got: %v", kbxIds)
	}
}

func TestRepoAndOciMtlsAndInsecureSkipVerify(t *testing.T) {
	// Generate synthetic CA, server cert, and client cert for mTLS tests
	caKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	caTmpl := &x509.Certificate{
		SerialNumber:          big.NewInt(1),
		Subject:               pkix.Name{CommonName: "mtls-test-ca"},
		NotBefore:             time.Now().Add(-time.Hour),
		NotAfter:              time.Now().Add(24 * time.Hour),
		KeyUsage:              x509.KeyUsageCertSign | x509.KeyUsageCRLSign,
		BasicConstraintsValid: true,
		IsCA:                  true,
	}
	caDER, _ := x509.CreateCertificate(rand.Reader, caTmpl, caTmpl, &caKey.PublicKey, caKey)
	caCert, _ := x509.ParseCertificate(caDER)
	caPEM := string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: caDER}))
	caPool := x509.NewCertPool()
	caPool.AddCert(caCert)

	srvKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	srvTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(2),
		Subject:      pkix.Name{CommonName: "127.0.0.1"},
		IPAddresses:  []net.IP{net.ParseIP("127.0.0.1")},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	srvDER, _ := x509.CreateCertificate(rand.Reader, srvTmpl, caCert, &srvKey.PublicKey, caKey)
	srvKeyDER, _ := x509.MarshalECPrivateKey(srvKey)
	srvCert, _ := tls.X509KeyPair(
		pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: srvDER}),
		pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: srvKeyDER}),
	)

	cliKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	cliTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(3),
		Subject:      pkix.Name{CommonName: "mtls-client"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageClientAuth},
	}
	cliDER, _ := x509.CreateCertificate(rand.Reader, cliTmpl, caCert, &cliKey.PublicKey, caKey)
	cliKeyDER, _ := x509.MarshalECPrivateKey(cliKey)
	cliCertPEM := string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: cliDER}))
	cliKeyPEM := string(pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: cliKeyDER}))

	// Start mTLS HTTPS server serving both classic /repo/index.yaml and OCI /v2/org/demo/tags/list
	mtlsSrv := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/repo/index.yaml":
			w.Header().Set("Content-Type", "application/x-yaml")
			_, _ = w.Write([]byte("apiVersion: v1\nentries:\n  demo:\n  - name: demo\n    version: 1.0.0\n    urls:\n    - demo-1.0.0.tgz\n"))
		case "/v2/org/demo/tags/list":
			writeJSON(w, 200, map[string]any{"name": "org/demo", "tags": []string{"1.0.0"}})
		default:
			http.NotFound(w, r)
		}
	}))
	mtlsSrv.TLS = &tls.Config{
		MinVersion:   tls.VersionTLS12,
		Certificates: []tls.Certificate{srvCert},
		ClientCAs:    caPool,
		ClientAuth:   tls.RequireAndVerifyClientCert,
	}
	mtlsSrv.StartTLS()
	defer mtlsSrv.Close()

	// Without client cert -> TLS failure
	noCertRepo := dispatchJSON(t, "searchRepositoryCharts", map[string]any{
		"connection": map[string]any{
			"baseUrl":          mtlsSrv.URL + "/repo",
			"caCertificatePem": caPEM,
		},
	})
	if noCertRepo["ok"] != false {
		t.Fatalf("expected mTLS failure without client cert, got: %v", noCertRepo)
	}

	// Classic repo with mTLS + CA succeeds
	okRepo := dispatchJSON(t, "searchRepositoryCharts", map[string]any{
		"connection": map[string]any{
			"baseUrl":              mtlsSrv.URL + "/repo",
			"caCertificatePem":     caPEM,
			"clientCertificatePem": cliCertPEM,
			"clientKeyPem":         cliKeyPEM,
		},
	})
	if okRepo["ok"] != true || int(okRepo["result"].(map[string]any)["total"].(float64)) != 1 {
		t.Fatalf("mTLS classic repo search failed: %v", okRepo)
	}

	// Classic repo with mTLS + insecureSkipVerify (no CA) succeeds
	skipVerifyRepo := dispatchJSON(t, "searchRepositoryCharts", map[string]any{
		"connection": map[string]any{
			"baseUrl":              mtlsSrv.URL + "/repo",
			"clientCertificatePem": cliCertPEM,
			"clientKeyPem":         cliKeyPEM,
			"insecureSkipVerify":   true,
		},
	})
	if skipVerifyRepo["ok"] != true {
		t.Fatalf("mTLS + insecureSkipVerify repo search failed: %v", skipVerifyRepo)
	}

	// OCI with mTLS + CA succeeds
	okOci := dispatchJSON(t, "listOciTags", map[string]any{
		"connection": map[string]any{
			"registryUrl":          mtlsSrv.URL,
			"repository":           "org/demo",
			"caCertificatePem":     caPEM,
			"clientCertificatePem": cliCertPEM,
			"clientKeyPem":         cliKeyPEM,
		},
	})
	if okOci["ok"] != true || len(okOci["result"].(map[string]any)["tags"].([]any)) != 1 {
		t.Fatalf("mTLS OCI listTags failed: %v", okOci)
	}

	// OCI with mTLS + insecureSkipVerify succeeds
	skipVerifyOci := dispatchJSON(t, "listOciTags", map[string]any{
		"connection": map[string]any{
			"registryUrl":          mtlsSrv.URL,
			"repository":           "org/demo",
			"clientCertificatePem": cliCertPEM,
			"clientKeyPem":         cliKeyPEM,
			"insecureSkipVerify":   true,
		},
	})
	if skipVerifyOci["ok"] != true {
		t.Fatalf("mTLS + insecureSkipVerify OCI listTags failed: %v", skipVerifyOci)
	}
}

// P1-03: Cross-origin 3xx redirects must NOT present the repository/OCI mTLS client certificate
// or Authorization header to the secondary redirect target origin.
func TestCrossOriginRedirectStripsMtlsClientCert(t *testing.T) {
	caKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	caTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "p103-ca"},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(24 * time.Hour),
		KeyUsage: x509.KeyUsageCertSign | x509.KeyUsageCRLSign, BasicConstraintsValid: true, IsCA: true,
	}
	caDER, _ := x509.CreateCertificate(rand.Reader, caTmpl, caTmpl, &caKey.PublicKey, caKey)
	caCert, _ := x509.ParseCertificate(caDER)
	caPEM := string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: caDER}))
	caPool := x509.NewCertPool()
	caPool.AddCert(caCert)

	makeServerCert := func(serial int64) tls.Certificate {
		k, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
		tmpl := &x509.Certificate{
			SerialNumber: big.NewInt(serial), Subject: pkix.Name{CommonName: "127.0.0.1"},
			IPAddresses: []net.IP{net.ParseIP("127.0.0.1")},
			NotBefore:   time.Now().Add(-time.Hour), NotAfter: time.Now().Add(24 * time.Hour),
			KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		}
		d, _ := x509.CreateCertificate(rand.Reader, tmpl, caCert, &k.PublicKey, caKey)
		kd, _ := x509.MarshalECPrivateKey(k)
		c, _ := tls.X509KeyPair(
			pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: d}),
			pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: kd}),
		)
		return c
	}
	cliKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	cliTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(10), Subject: pkix.Name{CommonName: "p103-client"},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(24 * time.Hour),
		KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageClientAuth},
	}
	cliDER, _ := x509.CreateCertificate(rand.Reader, cliTmpl, caCert, &cliKey.PublicKey, caKey)
	cliKeyDER, _ := x509.MarshalECPrivateKey(cliKey)
	cliCertPEM := string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: cliDER}))
	cliKeyPEM := string(pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: cliKeyDER}))

	chartB64 := buildInMemoryChart(t, "1.0.0", "")
	chartBytes, _ := base64.StdEncoding.DecodeString(chartB64)
	chartSHA := sha256Hex(chartBytes)

	var mu sync.Mutex
	var primarySawCerts, cdnSawCerts int
	var cdnSawAuth string
	ociBlobs := map[string][]byte{}
	ociManifests := map[string][]byte{}
	ociTags := map[string]string{}

	// Secondary cross-origin HTTPS CDN requesting client cert (RequestClientCert, optional)
	cdnSrv := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		if r.TLS != nil && len(r.TLS.PeerCertificates) > 0 {
			cdnSawCerts += len(r.TLS.PeerCertificates)
		}
		if a := r.Header.Get("Authorization"); a != "" {
			cdnSawAuth = a
		}
		mu.Unlock()
		switch {
		case r.URL.Path == "/cdn/webapp-1.0.0.tgz":
			w.Header().Set("Content-Type", "application/gzip")
			_, _ = w.Write(chartBytes)
		case strings.HasPrefix(r.URL.Path, "/oci-cdn/"):
			dgst := strings.TrimPrefix(r.URL.Path, "/oci-cdn/")
			mu.Lock()
			data, ok := ociBlobs[dgst]
			mu.Unlock()
			if !ok {
				http.NotFound(w, r)
				return
			}
			w.Header().Set("Content-Type", "application/octet-stream")
			_, _ = w.Write(data)
		default:
			http.NotFound(w, r)
		}
	}))
	cdnSrv.TLS = &tls.Config{
		MinVersion:   tls.VersionTLS12,
		Certificates: []tls.Certificate{makeServerCert(2)},
		ClientCAs:    caPool,
		ClientAuth:   tls.RequestClientCert,
	}
	cdnSrv.StartTLS()
	defer cdnSrv.Close()

	// Primary HTTPS repo + OCI origin requiring client cert
	primarySrv := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		if r.TLS != nil && len(r.TLS.PeerCertificates) > 0 {
			primarySawCerts += len(r.TLS.PeerCertificates)
		}
		mu.Unlock()
		switch {
		case r.URL.Path == "/repo/index.yaml":
			w.Header().Set("Content-Type", "application/x-yaml")
			_, _ = fmt.Fprintf(w, "apiVersion: v1\nentries:\n  webapp:\n  - name: webapp\n    version: 1.0.0\n    digest: %s\n    urls:\n    - /repo/webapp-1.0.0.tgz\n", chartSHA)
		case r.URL.Path == "/repo/webapp-1.0.0.tgz":
			http.Redirect(w, r, cdnSrv.URL+"/cdn/webapp-1.0.0.tgz", http.StatusFound)
		case strings.HasPrefix(r.URL.Path, "/v2/org/webapp/"):
			route := strings.TrimPrefix(r.URL.Path, "/v2/org/webapp/")
			mu.Lock()
			defer mu.Unlock()
			switch {
			case r.Method == http.MethodPost && route == "blobs/uploads/":
				w.Header().Set("Location", "/v2/org/webapp/blobs/uploads/u1")
				w.WriteHeader(202)
			case r.Method == http.MethodPut && strings.HasPrefix(route, "blobs/uploads/"):
				data, _ := io.ReadAll(r.Body)
				dgst := r.URL.Query().Get("digest")
				ociBlobs[dgst] = data
				w.Header().Set("Docker-Content-Digest", dgst)
				w.WriteHeader(201)
			case r.Method == http.MethodPut && strings.HasPrefix(route, "manifests/"):
				ref := strings.TrimPrefix(route, "manifests/")
				data, _ := io.ReadAll(r.Body)
				dgst := "sha256:" + sha256Hex(data)
				ociManifests[dgst] = data
				ociTags[ref] = dgst
				w.Header().Set("Docker-Content-Digest", dgst)
				w.WriteHeader(201)
			case (r.Method == http.MethodGet || r.Method == http.MethodHead) && strings.HasPrefix(route, "manifests/"):
				ref := strings.TrimPrefix(route, "manifests/")
				dgst, ok := ociTags[ref]
				if !ok {
					dgst = ref
				}
				data, exists := ociManifests[dgst]
				if !exists {
					http.NotFound(w, r)
					return
				}
				w.Header().Set("Content-Type", spec.MediaTypeImageManifest)
				w.Header().Set("Docker-Content-Digest", dgst)
				w.Header().Set("Content-Length", fmt.Sprintf("%d", len(data)))
				if r.Method == http.MethodGet {
					_, _ = w.Write(data)
				}
			case r.Method == http.MethodGet && strings.HasPrefix(route, "blobs/"):
				dgst := strings.TrimPrefix(route, "blobs/")
				http.Redirect(w, r, cdnSrv.URL+"/oci-cdn/"+dgst, http.StatusTemporaryRedirect)
			default:
				http.NotFound(w, r)
			}
		default:
			http.NotFound(w, r)
		}
	}))
	primarySrv.TLS = &tls.Config{
		MinVersion:   tls.VersionTLS12,
		Certificates: []tls.Certificate{makeServerCert(3)},
		ClientCAs:    caPool,
		ClientAuth:   tls.RequireAndVerifyClientCert,
	}
	primarySrv.StartTLS()
	defer primarySrv.Close()

	// 1. Classic repo pull across HTTPS redirect
	repoPull := dispatchJSON(t, "pullRepositoryChart", map[string]any{
		"connection": map[string]any{
			"baseUrl":              primarySrv.URL + "/repo",
			"caCertificatePem":     caPEM,
			"clientCertificatePem": cliCertPEM,
			"clientKeyPem":         cliKeyPEM,
			"auth":                 map[string]any{"type": "BEARER", "token": "secret-tok"},
		},
		"chartName": "webapp",
		"version":   "1.0.0",
	})
	if repoPull["ok"] != true {
		t.Fatalf("classic repo mTLS pull with cross-origin redirect failed: %v", repoPull)
	}
	if primarySawCerts == 0 || cdnSawCerts != 0 || cdnSawAuth != "" {
		t.Fatalf("P1-03 classic repo leak: primaryCerts=%d cdnCerts=%d cdnAuth=%q", primarySawCerts, cdnSawCerts, cdnSawAuth)
	}

	// 2. OCI push (same-origin mTLS) then pull (307 cross-origin blob redirect)
	ociConn := map[string]any{
		"registryUrl":          primarySrv.URL,
		"repository":           "org/webapp",
		"caCertificatePem":     caPEM,
		"clientCertificatePem": cliCertPEM,
		"clientKeyPem":         cliKeyPEM,
		"auth":                 map[string]any{"type": "BEARER", "token": "oci-secret"},
	}
	if push := dispatchJSON(t, "pushOciChart", map[string]any{
		"connection": ociConn,
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
	}); push["ok"] != true {
		t.Fatalf("OCI mTLS push failed: %v", push)
	}
	if pull := dispatchJSON(t, "pullOciChart", map[string]any{
		"connection": ociConn,
		"selector":   map[string]any{"kind": "TAG", "value": "1.0.0"},
	}); pull["ok"] != true {
		t.Fatalf("OCI mTLS pull with cross-origin redirect failed: %v", pull)
	}
	if cdnSawCerts != 0 || cdnSawAuth != "" {
		t.Fatalf("P1-03 OCI leak: cdnCerts=%d cdnAuth=%q", cdnSawCerts, cdnSawAuth)
	}
}

func TestRepoProvenanceUrlOciLimitsDependencyErrorsAndKeyScrubbing(t *testing.T) {
	// P2-4: .prov URL resolution preserves query parameters on Path instead of appending to query.
	provURL, err := resolveProvenanceURL("https://charts.example.com/pkg/demo-1.0.0.tgz?sig=abc123#frag")
	if err != nil || provURL != "https://charts.example.com/pkg/demo-1.0.0.tgz.prov?sig=abc123" {
		t.Fatalf("P2-4 regression: unexpected prov URL: %q err=%v", provURL, err)
	}

	// Live repo server verifying .prov fetch with query string & P3-16 negative search limit.
	chartB64 := buildInMemoryChart(t, "1.0.0", "")
	chartRaw, _ := base64.StdEncoding.DecodeString(chartB64)
	chartSHA := sha256Hex(chartRaw)
	var seenProvPath, seenProvQuery string
	var repoSrv *httptest.Server
	repoSrv = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/index.yaml":
			w.Header().Set("Content-Type", "application/yaml")
			_, _ = w.Write([]byte("apiVersion: v1\nentries:\n  webapp:\n    - name: webapp\n      version: 1.0.0\n      digest: " + chartSHA + "\n      urls:\n        - " + repoSrv.URL + "/charts/webapp-1.0.0.tgz?token=xyz\n"))
		case "/charts/webapp-1.0.0.tgz":
			_, _ = w.Write(chartRaw)
		case "/charts/webapp-1.0.0.tgz.prov":
			seenProvPath = r.URL.Path
			seenProvQuery = r.URL.RawQuery
			_, _ = w.Write([]byte("synthetic-prov"))
		default:
			http.NotFound(w, r)
		}
	}))
	defer repoSrv.Close()

	repoConn := map[string]any{"baseUrl": repoSrv.URL, "allowInsecureHttp": true}
	pulled := dispatchJSON(t, "pullRepositoryChart", map[string]any{
		"connection":      repoConn,
		"chartName":       "webapp",
		"version":         "1.0.0",
		"fetchProvenance": true,
	})
	if pulled["ok"] != true {
		t.Fatalf("P2-4 regression: pullRepositoryChart with query URL + fetchProvenance failed: %v", pulled)
	}
	if seenProvPath != "/charts/webapp-1.0.0.tgz.prov" || seenProvQuery != "token=xyz" {
		t.Fatalf("P2-4 regression: expected .prov path with preserved query, got path=%q query=%q", seenProvPath, seenProvQuery)
	}

	// P3-16: searchRepositoryCharts rejects negative limit/offset.
	negSearch := dispatchJSON(t, "searchRepositoryCharts", map[string]any{
		"connection": repoConn,
		"limit":      -1,
	})
	if negSearch["ok"] != false || negSearch["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("P3-16 regression: expected INVALID_REQUEST for negative search limit, got: %v", negSearch)
	}

	// P2-5 & P3-13 & P3-14 & P3-15: OCI regressions.
	cfgBytes := []byte(`{"name":"webapp","version":"1.0.0"}`)
	cfgDig := digest.FromBytes(cfgBytes)
	chartDig := digest.FromBytes(chartRaw)
	oversizedManifest, _ := json.Marshal(spec.Manifest{
		MediaType: spec.MediaTypeImageManifest,
		Config:    spec.Descriptor{MediaType: registry.ConfigMediaType, Digest: cfgDig, Size: int64(len(cfgBytes))},
		Layers: []spec.Descriptor{
			{MediaType: registry.ChartLayerMediaType, Digest: chartDig, Size: int64(len(chartRaw))},
			{MediaType: registry.ProvLayerMediaType, Digest: digest.FromBytes([]byte("p")), Size: ociProvMaxBytes + 1},
		},
	})
	dupChartManifest, _ := json.Marshal(spec.Manifest{
		MediaType: spec.MediaTypeImageManifest,
		Config:    spec.Descriptor{MediaType: registry.ConfigMediaType, Digest: cfgDig, Size: int64(len(cfgBytes))},
		Layers: []spec.Descriptor{
			{MediaType: registry.ChartLayerMediaType, Digest: chartDig, Size: int64(len(chartRaw))},
			{MediaType: registry.ChartLayerMediaType, Digest: chartDig, Size: int64(len(chartRaw))},
		},
	})
	ociSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/v2/":
			w.WriteHeader(http.StatusOK)
		case "/v2/org/demo/manifests/bigprov":
			w.Header().Set("Content-Type", spec.MediaTypeImageManifest)
			w.Header().Set("Docker-Content-Digest", digest.FromBytes(oversizedManifest).String())
			_, _ = w.Write(oversizedManifest)
		case "/v2/org/demo/manifests/dupchart":
			w.Header().Set("Content-Type", spec.MediaTypeImageManifest)
			w.Header().Set("Docker-Content-Digest", digest.FromBytes(dupChartManifest).String())
			_, _ = w.Write(dupChartManifest)
		case "/v2/org/demo/blobs/" + cfgDig.String():
			_, _ = w.Write(cfgBytes)
		case "/v2/org/demo/blobs/" + chartDig.String():
			_, _ = w.Write(chartRaw)
		default:
			http.NotFound(w, r)
		}
	}))
	defer ociSrv.Close()
	ociConn := map[string]any{"registryUrl": ociSrv.URL, "repository": "org/demo", "allowInsecureHttp": true}

	bigProvPull := dispatchJSON(t, "pullOciChart", map[string]any{
		"connection": ociConn,
		"selector":   map[string]any{"kind": "TAG", "value": "bigprov"},
	})
	if bigProvPull["ok"] != false || bigProvPull["error"].(map[string]any)["code"] != "INPUT_LIMIT" {
		t.Fatalf("P2-5 regression: expected INPUT_LIMIT for >1 MiB OCI provenance layer, got: %v", bigProvPull)
	}

	dupLayerResolve := dispatchJSON(t, "resolveOciChart", map[string]any{
		"connection": ociConn,
		"selector":   map[string]any{"kind": "TAG", "value": "dupchart"},
	})
	if dupLayerResolve["ok"] != false || dupLayerResolve["error"].(map[string]any)["code"] != "MANIFEST_INVALID" {
		t.Fatalf("P3-14 regression: expected MANIFEST_INVALID for duplicate OCI chart layers, got: %v", dupLayerResolve)
	}

	badTagPush := dispatchJSON(t, "pushOciChart", map[string]any{
		"connection": ociConn,
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"tag":        "bad:tag!",
	})
	if badTagPush["ok"] != false || badTagPush["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("P3-13 regression: expected INVALID_REQUEST for invalid OCI chart tag, got: %v", badTagPush)
	}
	badArtTagPush := dispatchJSON(t, "pushOciArtifact", map[string]any{
		"connection":    ociConn,
		"tag":           "-leading-dash",
		"artifactType":  "application/vnd.example+json",
		"payloadBase64": base64.StdEncoding.EncodeToString([]byte("{}")),
	})
	if badArtTagPush["ok"] != false || badArtTagPush["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("P3-13 regression: expected INVALID_REQUEST for invalid OCI artifact tag, got: %v", badArtTagPush)
	}

	badTagsLimit := dispatchJSON(t, "listOciTags", map[string]any{"connection": ociConn, "limit": -5})
	if badTagsLimit["ok"] != false || badTagsLimit["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("P3-15 regression: expected INVALID_REQUEST for negative listOciTags limit, got: %v", badTagsLimit)
	}

	// P3-4, P3-5, P3-7, P3-8: Dependency validations, underlying error classification, and alias listing.
	parentDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(parentDir, "charts", "myalias"), 0o755)
	_ = os.WriteFile(filepath.Join(parentDir, "Chart.yaml"), []byte(
		"apiVersion: v2\nname: parent\nversion: 1.0.0\ndependencies:\n  - name: subchart\n    alias: myalias\n    version: \"^1.0.0\"\n    repository: https://auth.example.invalid\n"), 0o644)
	_ = os.WriteFile(filepath.Join(parentDir, "charts", "myalias", "Chart.yaml"), []byte(
		"apiVersion: v2\nname: myalias\nversion: 1.2.0\n"), 0o644)

	listed := dispatchJSON(t, "listDependencies", map[string]any{
		"source": map[string]any{"type": "DIRECTORY", "path": parentDir},
	})
	if listed["ok"] != true {
		t.Fatalf("listDependencies failed: %v", listed)
	}
	depItems := listed["result"].(map[string]any)["dependencies"].([]any)
	if len(depItems) != 1 || depItems[0].(map[string]any)["status"] != "OK" {
		t.Fatalf("P3-8 regression: expected aliased vendored subchart status OK, got: %v", depItems)
	}

	badDepTimeout := dispatchJSON(t, "updateDependencies", map[string]any{
		"source":        map[string]any{"type": "DIRECTORY", "path": parentDir},
		"timeoutMillis": -10,
	})
	if badDepTimeout["ok"] != false || badDepTimeout["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("P3-4 regression: expected INVALID_REQUEST for negative dependency timeoutMillis, got: %v", badDepTimeout)
	}

	dupDepRepo := dispatchJSON(t, "updateDependencies", map[string]any{
		"source": map[string]any{"type": "DIRECTORY", "path": parentDir},
		"repositories": []map[string]any{
			{"declaredUrl": "https://auth.example.invalid/", "connection": repoConn},
			{"declaredUrl": "https://auth.example.invalid", "connection": repoConn},
		},
	})
	if dupDepRepo["ok"] != false || dupDepRepo["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("P3-5 regression: expected INVALID_REQUEST for duplicate repository declaration, got: %v", dupDepRepo)
	}

	unauthSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Error(w, "unauthorized", http.StatusUnauthorized)
	}))
	defer unauthSrv.Close()
	depUnauth := dispatchJSON(t, "updateDependencies", map[string]any{
		"source": map[string]any{"type": "DIRECTORY", "path": parentDir},
		"repositories": []map[string]any{
			{"declaredUrl": "https://auth.example.invalid", "connection": map[string]any{"baseUrl": unauthSrv.URL, "allowInsecureHttp": true}},
		},
	})
	if depUnauth["ok"] != false || depUnauth["error"].(map[string]any)["code"] != "REPOSITORY_UNAUTHORIZED" {
		t.Fatalf("P3-7 regression: expected REPOSITORY_UNAUTHORIZED (not DEPENDENCY_VERSION_MISMATCH), got: %v", depUnauth)
	}

	// P3-9: verifyProvenance rejects out-of-range verificationTimeEpochSeconds.
	badTime := dispatchJSON(t, "verifyProvenance", map[string]any{
		"chart":                        map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"expectedFileName":             "demo-1.0.0.tgz",
		"provenanceBase64":             base64.StdEncoding.EncodeToString([]byte("x")),
		"publicKeyBase64":              base64.StdEncoding.EncodeToString([]byte("y")),
		"verificationTimeEpochSeconds": -1,
	})
	if badTime["ok"] != false || badTime["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("P3-9 regression: expected INVALID_REQUEST for negative verificationTimeEpochSeconds, got: %v", badTime)
	}

	// P3-12: zeroPrivateKey scrubs ProtonMail go-crypto ECDSA/EdDSA/Ed25519/Ed448 private key material.
	pgpEcdsa := &pgpecdsa.PrivateKey{D: new(big.Int).SetBytes([]byte{0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88})}
	zeroPrivateKey(&packet.PrivateKey{PrivateKey: pgpEcdsa})
	for _, w := range pgpEcdsa.D.Bits() {
		if w != 0 {
			t.Fatalf("P3-12 regression: ProtonMail ECDSA private key bits were not scrubbed")
		}
	}
	pgpEddsa := &eddsa.PrivateKey{D: []byte{1, 2, 3, 4, 5, 6, 7, 8}}
	zeroPrivateKey(&packet.PrivateKey{PrivateKey: pgpEddsa})
	for _, b := range pgpEddsa.D {
		if b != 0 {
			t.Fatalf("P3-12 regression: ProtonMail EdDSA private key bytes were not scrubbed")
		}
	}
	pgpEd25519 := &ed25519.PrivateKey{Key: []byte{9, 10, 11, 12, 13, 14, 15, 16}}
	zeroPrivateKey(&packet.PrivateKey{PrivateKey: pgpEd25519})
	for _, b := range pgpEd25519.Key {
		if b != 0 {
			t.Fatalf("P3-12 regression: ProtonMail Ed25519 private key bytes were not scrubbed")
		}
	}
	pgpEd448 := &ed448.PrivateKey{Key: []byte{21, 22, 23, 24, 25, 26, 27, 28}}
	zeroPrivateKey(&packet.PrivateKey{PrivateKey: pgpEd448})
	for _, b := range pgpEd448.Key {
		if b != 0 {
			t.Fatalf("P3-12 regression: ProtonMail Ed448 private key bytes were not scrubbed")
		}
	}
}
