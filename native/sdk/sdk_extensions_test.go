// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"encoding/base64"
	"encoding/json"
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
)

func TestCreateChartAndRepositoryIndexGenerationAndMerge(t *testing.T) {
	// 1. Default helm create scaffold with deterministic epoch
	created1 := dispatchJSON(t, "createChart", map[string]any{
		"name":                   "starter-app",
		"version":                "1.0.0",
		"appVersion":             "2.1.0",
		"description":            "Scaffolded chart",
		"sourceDateEpochSeconds": int64(1700000000),
	})
	if created1["ok"] != true {
		t.Fatalf("createChart failed: %v", created1)
	}
	res1 := created1["result"].(map[string]any)
	arch1 := res1["archive"].(map[string]any)
	if arch1["fileName"] != "starter-app-1.0.0.tgz" {
		t.Fatalf("unexpected fileName: %v", arch1["fileName"])
	}
	files := res1["files"].([]any)
	if len(files) == 0 {
		t.Fatal("expected scaffolded files")
	}

	// Verify created chart renders cleanly via template
	tmpl := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": arch1["archiveBase64"]},
		"releaseName": "demo",
		"namespace":   "default",
	})
	if tmpl["ok"] != true || !strings.Contains(tmpl["result"].(map[string]any)["manifest"].(string), "Deployment") {
		t.Fatalf("created chart failed template render: %v", tmpl)
	}

	// 2. CreateFrom custom starter archive
	fromStarter := dispatchJSON(t, "createChart", map[string]any{
		"name":       "derived-app",
		"version":    "1.1.0",
		"starter":    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": arch1["archiveBase64"]},
		"appVersion": "3.0.0",
	})
	if fromStarter["ok"] != true {
		t.Fatalf("createChart with starter failed: %v", fromStarter)
	}
	arch2 := fromStarter["result"].(map[string]any)["archive"].(map[string]any)

	// 3. Generate classic repository index.yaml + incremental merge
	idx1 := dispatchJSON(t, "generateRepositoryIndex", map[string]any{
		"charts":                  []map[string]any{{"chart": map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": arch1["archiveBase64"]}}},
		"baseUrl":                 "https://charts.example.com/repo",
		"generatedAtEpochSeconds": int64(1700000000),
		"annotations":             map[string]string{"owner": "platform"},
	})
	if idx1["ok"] != true {
		t.Fatalf("generateRepositoryIndex failed: %v", idx1)
	}
	idxRes1 := idx1["result"].(map[string]any)
	if int(idxRes1["chartCount"].(float64)) != 1 || int(idxRes1["versionCount"].(float64)) != 1 {
		t.Fatalf("unexpected counts: %v", idxRes1)
	}
	yaml1 := idxRes1["indexYaml"].(string)
	if !strings.Contains(yaml1, "https://charts.example.com/repo/starter-app-1.0.0.tgz") {
		t.Fatalf("missing chart URL in index: %s", yaml1)
	}

	// Merge second chart into existing index
	idx2 := dispatchJSON(t, "generateRepositoryIndex", map[string]any{
		"charts":                  []map[string]any{{"chart": map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": arch2["archiveBase64"]}}},
		"baseUrl":                 "https://charts.example.com/repo",
		"existingIndexYaml":       yaml1,
		"generatedAtEpochSeconds": int64(1700000100),
	})
	if idx2["ok"] != true {
		t.Fatalf("incremental merge generateRepositoryIndex failed: %v", idx2)
	}
	idxRes2 := idx2["result"].(map[string]any)
	if int(idxRes2["chartCount"].(float64)) != 2 || int(idxRes2["versionCount"].(float64)) != 2 {
		t.Fatalf("expected 2 merged charts, got: %v", idxRes2)
	}
}

func TestPostRendererStrictSubNotesAndLintSubcharts(t *testing.T) {
	dir := t.TempDir()
	// Root chart with a hook, a Deployment, a ConfigMap, a schema, and a vendored subchart with NOTES.txt & a lint issue!
	mustWrite := func(rel, content string) {
		full := filepath.Join(dir, rel)
		if err := os.MkdirAll(filepath.Dir(full), 0755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(full, []byte(content), 0644); err != nil {
			t.Fatal(err)
		}
	}
	mustWrite("Chart.yaml", "apiVersion: v2\nname: rootapp\nversion: 1.0.0\ntype: application\nannotations:\n  team: core\n")
	mustWrite("values.yaml", "replicas: 1\n")
	mustWrite("values.schema.json", `{"type":"object","properties":{"replicas":{"type":"integer","minimum":1}}}`)
	mustWrite("templates/NOTES.txt", "ROOT-NOTES\n")
	mustWrite("templates/app.yaml", `apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ .Release.Name }}-cfg
data:
  key: val
---
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ .Release.Name }}-dep
spec:
  replicas: {{ .Values.replicas }}
  selector:
    matchLabels:
      app: test
  template:
    metadata:
      labels:
        app: test
    spec:
      containers:
      - name: web
        image: docker.io/library/nginx:1.25
---
apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ .Release.Name }}-hook
  annotations:
    "helm.sh/hook": post-install
data:
  hook: "yes"
`)
	// Subchart with NOTES.txt and missing Chart.yaml description (produces lint warning under withSubcharts!)
	mustWrite("charts/child/Chart.yaml", "apiVersion: v2\nname: child\nversion: 0.1.0\n")
	mustWrite("charts/child/templates/NOTES.txt", "CHILD-NOTES\n")
	mustWrite("charts/child/templates/cm.yaml", "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: child-cm\ndata:\n  c: \"1\"\n")

	// 1. SubNotes false vs true
	noSub := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": dir},
		"releaseName": "rel",
		"namespace":   "ns",
		"subNotes":    false,
	})
	if noSub["ok"] != true {
		t.Fatalf("template subNotes=false failed: %v", noSub)
	}
	if strings.Contains(noSub["result"].(map[string]any)["notes"].(string), "CHILD-NOTES") {
		t.Fatalf("subNotes=false should exclude subchart NOTES.txt: %v", noSub["result"])
	}
	withSub := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": dir},
		"releaseName": "rel",
		"namespace":   "ns",
		"subNotes":    true,
	})
	if withSub["ok"] != true || !strings.Contains(withSub["result"].(map[string]any)["notes"].(string), "CHILD-NOTES") {
		t.Fatalf("subNotes=true must include subchart NOTES.txt: %v", withSub)
	}

	// 2. Declarative PostRenderer with labels, podTemplateLabels, imageRewrites, mergePatch, jsonPatch, and NO_HOOKS!
	postRendered := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": dir},
		"releaseName": "rel",
		"namespace":   "ns",
		"postRenderer": map[string]any{
			"strategy":             "NO_HOOKS",
			"addLabels":            map[string]string{"corp.io/managed": "yes"},
			"addPodTemplateLabels": map[string]string{"corp.io/pod": "injected"},
			"imageRewrites":        []map[string]string{{"fromPrefix": "docker.io/library/", "toPrefix": "mirror.internal/"}},
			"mergePatches": []map[string]any{{
				"target":    map[string]string{"kind": "Deployment"},
				"patchJson": `{"spec":{"replicas":5}}`,
			}},
			"jsonPatches": []map[string]any{{
				"target":    map[string]string{"kind": "ConfigMap", "name": "rel-cfg"},
				"patchJson": `[{"op":"add","path":"/data/patched","value":"true"}]`,
			}},
		},
	})
	if postRendered["ok"] != true {
		t.Fatalf("postRenderer template failed: %v", postRendered)
	}
	prManifest := postRendered["result"].(map[string]any)["manifest"].(string)
	for _, want := range []string{"corp.io/managed: \"yes\"", "corp.io/pod: injected", "mirror.internal/nginx:1.25", "replicas: 5", "patched: \"true\""} {
		if !strings.Contains(prManifest, want) {
			t.Fatalf("post-rendered manifest missing %q:\n%s", want, prManifest)
		}
	}
	prHooks := postRendered["result"].(map[string]any)["hooks"].([]any)
	if len(prHooks) != 1 || strings.Contains(prHooks[0].(map[string]any)["manifest"].(string), "corp.io/managed") {
		t.Fatalf("NO_HOOKS must leave hook document untouched: %v", prHooks)
	}

	// 3. Strict mode fails on undefined template variable
	strictDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(strictDir, "templates"), 0755)
	_ = os.WriteFile(filepath.Join(strictDir, "Chart.yaml"), []byte("apiVersion: v2\nname: stricttest\nversion: 1.0.0\n"), 0644)
	_ = os.WriteFile(filepath.Join(strictDir, "templates/cm.yaml"), []byte("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: cm\ndata:\n  v: {{ .Values.undefinedVar | quote }}\n"), 0644)
	strictFail := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": strictDir},
		"releaseName": "rel",
		"namespace":   "ns",
		"strict":      true,
	})
	if strictFail["ok"] != false || strictFail["error"].(map[string]any)["code"] != "RENDER_ERROR" {
		t.Fatalf("expected strict=true RENDER_ERROR for undefined var, got: %v", strictFail)
	}

	// 4. Lint withSubcharts + skipSchemaValidation
	lintFailSchema := dispatchJSON(t, "lint", map[string]any{
		"source":               map[string]any{"type": "DIRECTORY", "path": dir},
		"namespace":            "ns",
		"values":               map[string]any{"values": map[string]any{"replicas": -1}},
		"strict":               false,
		"skipSchemaValidation": false,
	})
	if lintFailSchema["ok"] != true || lintFailSchema["result"].(map[string]any)["passed"] != false {
		t.Fatalf("expected lint to fail schema validation when skipSchemaValidation=false: %v", lintFailSchema)
	}
	lintSkipSchema := dispatchJSON(t, "lint", map[string]any{
		"source":               map[string]any{"type": "DIRECTORY", "path": dir},
		"namespace":            "ns",
		"values":               map[string]any{"values": map[string]any{"replicas": -1}},
		"strict":               false,
		"withSubcharts":        true,
		"skipSchemaValidation": true,
	})
	if lintSkipSchema["ok"] != true {
		t.Fatalf("lint withSubcharts + skipSchemaValidation failed: %v", lintSkipSchema)
	}
	// Verify subchart diagnostics are prefixed with charts/child/...
	foundSub := false
	for _, item := range lintSkipSchema["result"].(map[string]any)["diagnostics"].([]any) {
		if strings.HasPrefix(item.(map[string]any)["path"].(string), "charts/child") {
			foundSub = true
		}
	}
	if !foundSub {
		t.Fatalf("expected subchart diagnostics with charts/child prefix, got: %v", lintSkipSchema["result"])
	}
}

func TestClusterLookupImpersonationMetadataDiffFullReadinessGenerateNameReplaceAndSQLValidation(t *testing.T) {
	srv := startMockK8s(t, "v1.35.0-eks-ext1", "1", "35", "")

	// Seed a live ConfigMap for template lookup!
	srv.mu.Lock()
	srv.objects["v1/configmaps/prod/shared-seed"] = map[string]any{
		"apiVersion": "v1",
		"kind":       "ConfigMap",
		"metadata":   map[string]any{"name": "shared-seed", "namespace": "prod", "uid": srv.nextUID(), "resourceVersion": srv.nextRV()},
		"data":       map[string]any{"endpoint": "https://lookup-resolved.internal"},
	}
	srv.mu.Unlock()

	// 1. Impersonation headers sent on clusterCapabilities
	impConn := srv.bearerConn()
	impConn["impersonate"] = map[string]any{
		"userName": "alice@example.com",
		"uid":      "u-42",
		"groups":   []string{"platform-admins", "dev"},
		"extra":    map[string][]string{"tenant": {"acme"}},
	}
	capResp := dispatchJSON(t, "clusterCapabilities", map[string]any{"connection": impConn})
	if capResp["ok"] != true {
		t.Fatalf("impersonated clusterCapabilities failed: %v", capResp)
	}
	srv.mu.Lock()
	gotUser, gotUID, gotGroups, gotExtra := srv.lastImpersonateUser, srv.lastImpersonateUID, srv.lastImpersonateGroups, srv.lastImpersonateExtra
	srv.mu.Unlock()
	if gotUser != "alice@example.com" || gotUID != "u-42" || len(gotGroups) != 2 || gotExtra != "acme" {
		t.Fatalf("impersonation headers mismatch: user=%q uid=%q groups=%v extra=%q", gotUser, gotUID, gotGroups, gotExtra)
	}

	// 2. Online cluster-aware template with {{ lookup ... }}
	lookupDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(lookupDir, "templates"), 0755)
	_ = os.WriteFile(filepath.Join(lookupDir, "Chart.yaml"), []byte("apiVersion: v2\nname: lookupdemo\nversion: 1.0.0\nannotations:\n  owner: team-a\n"), 0644)
	_ = os.WriteFile(filepath.Join(lookupDir, "templates/cm.yaml"), []byte(`{{- $cm := lookup "v1" "ConfigMap" "prod" "shared-seed" }}
apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ .Release.Name }}-out
data:
  resolved: {{ if $cm }}{{ $cm.data.endpoint | quote }}{{ else }}"none"{{ end }}
`), 0644)
	lookupRes := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": lookupDir},
		"releaseName": "lrel",
		"namespace":   "prod",
		"connection":  srv.bearerConn(),
	})
	if lookupRes["ok"] != true {
		t.Fatalf("online template lookup failed: %v", lookupRes)
	}
	if !strings.Contains(lookupRes["result"].(map[string]any)["manifest"].(string), "https://lookup-resolved.internal") {
		t.Fatalf("lookup template did not resolve live ConfigMap data: %v", lookupRes["result"])
	}
	if lookupRes["result"].(map[string]any)["cluster"] == nil {
		t.Fatalf("expected cluster version info on online template result")
	}

	// 3. Install with nameTemplate + PostRenderer, then upgrade, getReleaseMetadata, full kstatus readiness, diffReleaseRevisions, uninstall --keep-history + replace!
	chartV1 := buildInMemoryChart(t, "1.0.0", "")
	chartV2 := buildInMemoryChart(t, "2.0.0", `---
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: {{ .Release.Name }}-ing
spec:
  rules:
  - host: ext.local
`)
	instAuto := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod"},
		"nameTemplate":             "auto-app-demo",
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"labels":                   map[string]string{"env": "staging"},
		"disableOpenApiValidation": true,
		"postRenderer": map[string]any{
			"addLabels": map[string]string{"injected-by": "postrenderer"},
		},
	})
	if instAuto["ok"] != true {
		t.Fatalf("install with nameTemplate+postRenderer failed: %v", instAuto)
	}
	genName := instAuto["result"].(map[string]any)["release"].(map[string]any)["name"].(string)
	if genName != "auto-app-demo" {
		t.Fatalf("expected nameTemplate auto-app-demo, got %q", genName)
	}
	// Verify post-rendered label reached the live Kubernetes ConfigMap!
	srv.mu.Lock()
	cmMeta := srv.objects["v1/configmaps/prod/auto-app-demo-cfg"]["metadata"].(map[string]any)
	cmLabels := cmMeta["labels"].(map[string]any)
	srv.mu.Unlock()
	if cmLabels["injected-by"] != "postrenderer" {
		t.Fatalf("expected post-rendered label on live ConfigMap, got %v", cmLabels)
	}

	// Lightweight getReleaseMetadata
	metaResp := dispatchJSON(t, "getReleaseMetadata", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": genName},
	})
	if metaResp["ok"] != true {
		t.Fatalf("getReleaseMetadata failed: %v", metaResp)
	}
	metaRes := metaResp["result"].(map[string]any)
	if metaRes["chartName"] != "webapp" || metaRes["chartVersion"] != "1.0.0" || metaRes["labels"].(map[string]any)["env"] != "staging" {
		t.Fatalf("unexpected getReleaseMetadata result: %v", metaRes)
	}

	// Upgrade to v2 (adds Ingress & updates Deployment/ConfigMap)
	upg := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": genName},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV2},
		"values":                   map[string]any{"values": map[string]any{"image": "nginx:1.27", "replicas": 3}},
		"disableOpenApiValidation": true,
	})
	if upg["ok"] != true {
		t.Fatalf("upgrade to v2 failed: %v", upg)
	}

	// Full-workload kstatus readiness across ConfigMap + Deployment + Ingress!
	readyResp := dispatchJSON(t, "getReleaseReadiness", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": genName},
	})
	if readyResp["ok"] != true {
		t.Fatalf("getReleaseReadiness failed: %v", readyResp)
	}
	readyRes := readyResp["result"].(map[string]any)
	if readyRes["allReady"] != true {
		t.Fatalf("expected allReady=true across ConfigMap+Deployment+Ingress, got: %v", readyRes)
	}
	if len(readyRes["resources"].([]any)) != 3 {
		t.Fatalf("expected 3 full-workload kstatus resources, got: %v", readyRes["resources"])
	}

	// Diff revision 1 -> 2 with includeYaml=true!
	diffResp := dispatchJSON(t, "diffReleaseRevisions", map[string]any{
		"connection":   srv.bearerConn(),
		"release":      map[string]any{"namespace": "prod", "name": genName},
		"fromRevision": 1,
		"toRevision":   2,
		"includeYaml":  true,
	})
	if diffResp["ok"] != true {
		t.Fatalf("diffReleaseRevisions failed: %v", diffResp)
	}
	diffRes := diffResp["result"].(map[string]any)
	if diffRes["chartChanged"] != true || diffRes["valuesChanged"] != true {
		t.Fatalf("expected chartChanged & valuesChanged true: %v", diffRes)
	}
	foundCreateIng := false
	for _, r := range diffRes["resources"].([]any) {
		rm := r.(map[string]any)
		if rm["kind"] == "Ingress" && rm["action"] == "CREATE" && strings.Contains(fmt.Sprint(rm["toYaml"]), "ext.local") {
			foundCreateIng = true
		}
	}
	if !foundCreateIng {
		t.Fatalf("expected CREATE Ingress diff entry with toYaml, got: %v", diffRes["resources"])
	}

	// Uninstall with keepHistory=true, then re-install with replace=true!
	if un := dispatchJSON(t, "uninstall", map[string]any{
		"connection":  srv.bearerConn(),
		"release":     map[string]any{"namespace": "prod", "name": genName},
		"keepHistory": true,
	}); un["ok"] != true {
		t.Fatalf("uninstall keepHistory failed: %v", un)
	}
	if rep := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": genName},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"replace":                  true,
		"disableOpenApiValidation": true,
	}); rep["ok"] != true {
		t.Fatalf("install replace=true failed: %v", rep)
	}

	// 4. SQL storage driver validation + unreachable DSN error MUST NOT leak password!
	badSQL := srv.bearerConn()
	badSQL["storageDriver"] = "SQL"
	badSQL["sqlConnectionString"] = "not-a-postgres-dsn"
	if r := dispatchJSON(t, "listReleases", map[string]any{"connection": badSQL, "namespace": "prod"}); r["ok"] != false || r["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("expected INVALID_REQUEST for bad SQL DSN: %v", r)
	}
	unreachSQL := srv.bearerConn()
	unreachSQL["storageDriver"] = "SQL"
	unreachSQL["sqlConnectionString"] = "postgres://helmuser:TOP_SECRET_SQL_PW@127.0.0.1:1/helmdb?sslmode=disable&connect_timeout=1"
	rSQL := dispatchJSON(t, "listReleases", map[string]any{"connection": unreachSQL, "namespace": "prod"})
	if rSQL["ok"] != false || rSQL["error"].(map[string]any)["code"] != "CLUSTER_UNREACHABLE" {
		t.Fatalf("expected CLUSTER_UNREACHABLE for unreachable SQL DSN, got: %v", rSQL)
	}
	if strings.Contains(fmt.Sprint(rSQL), "TOP_SECRET_SQL_PW") {
		t.Fatal("SECURITY BUG: SQL password leaked into error response!")
	}
}

func TestControlledOnlineDependenciesLocalFileDepRepoProvenanceAndGenericOCIArtifact(t *testing.T) {
	// Build a child subchart directory and archive
	subDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(subDir, "templates"), 0755)
	_ = os.WriteFile(filepath.Join(subDir, "Chart.yaml"), []byte("apiVersion: v2\nname: subchart\nversion: 1.2.0\ntype: application\n"), 0644)
	_ = os.WriteFile(filepath.Join(subDir, "templates/cm.yaml"), []byte("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-sub\ndata:\n  ok: \"1\"\n"), 0644)
	pkgSub := dispatchJSON(t, "package", map[string]any{"chartPath": subDir})
	subB64 := pkgSub["result"].(map[string]any)["archiveBase64"].(string)
	subBytes, _ := base64.StdEncoding.DecodeString(subB64)
	subSHA := pkgSub["result"].(map[string]any)["sha256"].(string)
	provContent := []byte("-----BEGIN PGP SIGNED MESSAGE-----\nfake-prov-payload\n-----END PGP SIGNATURE-----\n")

	// 1. Local HTTP repo serving index.yaml, .tgz, AND .tgz.prov!
	idxResp := dispatchJSON(t, "generateRepositoryIndex", map[string]any{
		"charts": []map[string]any{{"chart": map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": subB64}}},
	})
	idxYAML := idxResp["result"].(map[string]any)["indexYaml"].(string)

	repoSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/repo/index.yaml":
			_, _ = w.Write([]byte(idxYAML))
		case "/repo/subchart-1.2.0.tgz":
			_, _ = w.Write(subBytes)
		case "/repo/subchart-1.2.0.tgz.prov":
			_, _ = w.Write(provContent)
		default:
			http.NotFound(w, r)
		}
	}))
	defer repoSrv.Close()

	repoConn := map[string]any{
		"baseUrl":           repoSrv.URL + "/repo",
		"allowInsecureHttp": true,
	}

	// Pull with fetchProvenance=true
	pullProv := dispatchJSON(t, "pullRepositoryChart", map[string]any{
		"connection":      repoConn,
		"chartName":       "subchart",
		"version":         "^1.0.0",
		"fetchProvenance": true,
	})
	if pullProv["ok"] != true {
		t.Fatalf("pullRepositoryChart fetchProvenance=true failed: %v", pullProv)
	}
	if pullProv["result"].(map[string]any)["provenanceSha256"] != sha256Hex(provContent) {
		t.Fatalf("unexpected provenanceSha256: %v", pullProv["result"])
	}

	// 2. Parent chart mixing BOTH an online HTTP repository dependency AND a file:// local directory dependency!
	localDepDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(localDepDir, "templates"), 0755)
	_ = os.WriteFile(filepath.Join(localDepDir, "Chart.yaml"), []byte("apiVersion: v2\nname: localmod\nversion: 0.2.0\ntype: application\n"), 0644)
	_ = os.WriteFile(filepath.Join(localDepDir, "templates/cm.yaml"), []byte("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-local\ndata:\n  loc: \"yes\"\n"), 0644)

	parentDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(parentDir, "templates"), 0755)
	_ = os.WriteFile(filepath.Join(parentDir, "Chart.yaml"), []byte(fmt.Sprintf(`apiVersion: v2
name: mixed-umbrella
version: 1.0.0
type: application
dependencies:
- name: subchart
  version: "^1.0.0"
  repository: "%s/repo"
- name: localmod
  version: "0.2.0"
  repository: "file://../localmod"
`, repoSrv.URL)), 0644)
	_ = os.WriteFile(filepath.Join(parentDir, "templates/root.yaml"), []byte("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-root\ndata:\n  r: \"1\"\n"), 0644)

	upd := dispatchJSON(t, "updateDependencies", map[string]any{
		"source": map[string]any{"type": "DIRECTORY", "path": parentDir},
		"artifacts": []map[string]any{{
			"chart":      map[string]any{"type": "DIRECTORY", "path": localDepDir},
			"repository": "file://../localmod",
		}},
		"repositories": []map[string]any{{
			"declaredUrl": repoSrv.URL + "/repo",
			"connection":  repoConn,
		}},
	})
	if upd["ok"] != true {
		t.Fatalf("mixed online repo + file:// dependency update failed: %v", upd)
	}
	updRes := upd["result"].(map[string]any)
	if !strings.Contains(updRes["lockYaml"].(string), "file://../localmod") {
		t.Fatalf("lockYaml must preserve canonical file:// URL: %s", updRes["lockYaml"])
	}
	// Render assembled umbrella archive -> must contain subchart, localmod, and root ConfigMaps!
	rendered := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": updRes["archive"].(map[string]any)["archiveBase64"]},
		"releaseName": "mix",
		"namespace":   "default",
	})
	if rendered["ok"] != true {
		t.Fatalf("template of mixed umbrella failed: %v", rendered)
	}
	mText := rendered["result"].(map[string]any)["manifest"].(string)
	for _, want := range []string{"mix-sub", "mix-local", "mix-root"} {
		if !strings.Contains(mText, want) {
			t.Fatalf("expected %s in rendered umbrella manifest:\n%s", want, mText)
		}
	}
	_ = subSHA

	// 3. Generic OCI 1.1 artifact push + pull (SBOM JSON + annotations + overwrite conflict!)
	var mu sync.Mutex
	blobs := map[string][]byte{}
	manifests := map[string][]byte{}
	uploads := map[string]*bytes.Buffer{}
	ociSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		p := r.URL.Path
		if p == "/v2/" {
			w.WriteHeader(200)
			return
		}
		mu.Lock()
		defer mu.Unlock()
		switch {
		case strings.Contains(p, "/blobs/uploads/") && r.Method == http.MethodPost:
			id := fmt.Sprintf("u-%d", len(uploads)+1)
			uploads[id] = &bytes.Buffer{}
			w.Header().Set("Location", "/v2/org/sbom/blobs/uploads/"+id)
			w.WriteHeader(http.StatusAccepted)
		case strings.Contains(p, "/blobs/uploads/") && (r.Method == http.MethodPatch || r.Method == http.MethodPut):
			id := p[strings.LastIndex(p, "/")+1:]
			buf := uploads[id]
			if buf == nil {
				buf = &bytes.Buffer{}
				uploads[id] = buf
			}
			_, _ = io.Copy(buf, r.Body)
			if r.Method == http.MethodPut {
				dgst := r.URL.Query().Get("digest")
				blobs[dgst] = bytes.Clone(buf.Bytes())
				w.Header().Set("Docker-Content-Digest", dgst)
				w.WriteHeader(http.StatusCreated)
			} else {
				w.Header().Set("Location", p)
				w.WriteHeader(http.StatusAccepted)
			}
		case strings.Contains(p, "/blobs/") && (r.Method == http.MethodHead || r.Method == http.MethodGet):
			dgst := p[strings.LastIndex(p, "/")+1:]
			data, ok := blobs[dgst]
			if !ok {
				http.NotFound(w, r)
				return
			}
			w.Header().Set("Content-Length", fmt.Sprint(len(data)))
			w.Header().Set("Docker-Content-Digest", dgst)
			w.WriteHeader(200)
			if r.Method == http.MethodGet {
				_, _ = w.Write(data)
			}
		case strings.Contains(p, "/manifests/") && r.Method == http.MethodPut:
			ref := p[strings.LastIndex(p, "/")+1:]
			raw, _ := io.ReadAll(r.Body)
			dgst := "sha256:" + sha256Hex(raw)
			manifests[ref] = raw
			manifests[dgst] = raw
			w.Header().Set("Docker-Content-Digest", dgst)
			w.WriteHeader(http.StatusCreated)
		case strings.Contains(p, "/manifests/") && (r.Method == http.MethodHead || r.Method == http.MethodGet):
			ref := p[strings.LastIndex(p, "/")+1:]
			raw, ok := manifests[ref]
			if !ok {
				http.NotFound(w, r)
				return
			}
			w.Header().Set("Content-Type", "application/vnd.oci.image.manifest.v1+json")
			w.Header().Set("Content-Length", fmt.Sprint(len(raw)))
			w.Header().Set("Docker-Content-Digest", "sha256:"+sha256Hex(raw))
			w.WriteHeader(200)
			if r.Method == http.MethodGet {
				_, _ = w.Write(raw)
			}
		default:
			http.NotFound(w, r)
		}
	}))
	defer ociSrv.Close()

	sbom := []byte(`{"spdxVersion":"SPDX-2.3","name":"demo-sbom"}`)
	ociConn := map[string]any{
		"registryUrl":       ociSrv.URL,
		"repository":        "org/sbom",
		"allowInsecureHttp": true,
	}
	pushed := dispatchJSON(t, "pushOciArtifact", map[string]any{
		"connection":    ociConn,
		"tag":           "v1.0.0-sbom",
		"artifactType":  "application/vnd.spdx+json",
		"payloadBase64": base64.StdEncoding.EncodeToString(sbom),
		"annotations":   map[string]string{"org.opencontainers.image.title": "demo.spdx.json"},
	})
	if pushed["ok"] != true {
		t.Fatalf("pushOciArtifact failed: %v", pushed)
	}
	// Duplicate push with allowTagOverwrite=false -> CONFLICT
	dup := dispatchJSON(t, "pushOciArtifact", map[string]any{
		"connection":    ociConn,
		"tag":           "v1.0.0-sbom",
		"artifactType":  "application/vnd.spdx+json",
		"payloadBase64": base64.StdEncoding.EncodeToString(sbom),
	})
	if dup["ok"] != false || dup["error"].(map[string]any)["code"] != "CONFLICT" {
		t.Fatalf("expected CONFLICT on duplicate artifact tag, got: %v", dup)
	}
	pulled := dispatchJSON(t, "pullOciArtifact", map[string]any{
		"connection":            ociConn,
		"reference":             "v1.0.0-sbom",
		"expectedPayloadSha256": sha256Hex(sbom),
	})
	if pulled["ok"] != true {
		t.Fatalf("pullOciArtifact failed: %v", pulled)
	}
	pRes := pulled["result"].(map[string]any)
	decoded, _ := base64.StdEncoding.DecodeString(pRes["payloadBase64"].(string))
	if !bytes.Equal(decoded, sbom) || pRes["artifactType"] != "application/vnd.spdx+json" ||
		pRes["annotations"].(map[string]any)["org.opencontainers.image.title"] != "demo.spdx.json" {
		t.Fatalf("unexpected pullOciArtifact result: %v", pRes)
	}
}

func TestInstallWithGuardrailsPersistsToClusterStorage(t *testing.T) {
	srv := startMockK8s(t, "v1.35.0", "1", "35", "")
	conn := srv.bearerConn()

	chartB64 := buildInMemoryChart(t, "1.0.0", "")
	ins := dispatchJSON(t, "install", map[string]any{
		"connection": conn,
		"release":    map[string]any{"namespace": "default", "name": "guarded-rel"},
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"guardrails": map[string]any{
			"maxResources": 20,
			"disallowCrds": true,
		},
		"disableOpenApiValidation": true,
	})
	if ins["ok"] != true {
		t.Fatalf("install with guardrails failed: %v", ins)
	}
	// Verify the release was genuinely persisted to Kubernetes storage (not swallowed by DryRunClient memory driver).
	got := dispatchJSON(t, "getRelease", map[string]any{
		"connection": conn,
		"release":    map[string]any{"namespace": "default", "name": "guarded-rel"},
	})
	if got["ok"] != true {
		t.Fatalf("getRelease after guarded install failed (preflight mutated cfg?): %v", got)
	}
	st := dispatchJSON(t, "getReleaseStatus", map[string]any{
		"connection": conn,
		"release":    map[string]any{"namespace": "default", "name": "guarded-rel"},
	})
	if st["ok"] != true || st["result"].(map[string]any)["completion"] != "COMPLETE" {
		t.Fatalf("expected live resources PRESENT after guarded install: %v", st)
	}
}

// Keep unused archive/tar, compress/gzip, json, time imports cleanly referenced if needed.
var (
	_ = tar.TypeReg
	_ = gzip.BestSpeed
	_ = json.Valid
	_ = time.UTC
)
