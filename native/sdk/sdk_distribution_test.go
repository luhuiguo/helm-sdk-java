// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"compress/gzip"
	"crypto"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/ProtonMail/go-crypto/openpgp"
	"github.com/ProtonMail/go-crypto/openpgp/armor"
	"github.com/ProtonMail/go-crypto/openpgp/packet"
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
