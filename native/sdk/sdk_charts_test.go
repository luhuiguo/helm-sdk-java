// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	helmvalues "helm.sh/helm/v4/pkg/cli/values"
)

func dispatchJSON(t *testing.T, op string, req any) map[string]any {
	t.Helper()
	payload := map[string]any{"operation": op}
	if req != nil {
		payload["request"] = req
	}
	raw, err := json.Marshal(payload)
	if err != nil {
		t.Fatal(err)
	}
	resp := Dispatch(raw)
	var out map[string]any
	if err := json.Unmarshal(resp, &out); err != nil {
		t.Fatalf("invalid json response: %v (%s)", err, string(resp))
	}
	return out
}

func makeSampleChartDir(t *testing.T) string {
	t.Helper()
	dir := t.TempDir()
	mustWrite := func(rel string, data []byte) {
		p := filepath.Join(dir, filepath.FromSlash(rel))
		if err := os.MkdirAll(filepath.Dir(p), 0700); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p, data, 0600); err != nil {
			t.Fatal(err)
		}
	}
	mustWrite("Chart.yaml", []byte("apiVersion: v2\nname: demo\nversion: 1.2.3\nappVersion: '2.0'\ndescription: sample chart\n"))
	mustWrite("values.yaml", []byte("replicaCount: 1\nmessage: default-msg\nimage:\n  tag: v1\n"))
	mustWrite("values.schema.json", []byte(`{"type":"object","properties":{"replicaCount":{"type":"integer","minimum":1}}}`))
	mustWrite("README.md", []byte("# Demo Chart\n"))
	mustWrite("crds/widget.yaml", []byte("apiVersion: apiextensions.k8s.io/v1\nkind: CustomResourceDefinition\nmetadata:\n  name: widgets.example.invalid\n"))
	// Binary file intentionally starting with UTF-8 BOM bytes to verify no BOM corruption!
	mustWrite("files/blob.bin", []byte{0xEF, 0xBB, 0xBF, 0x00, 0x01, 0x02})
	mustWrite("templates/configmap.yaml", []byte(`apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ .Release.Name }}-cfg
  labels:
    helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
data:
  message: {{ .Values.message | quote }}
  replicas: {{ .Values.replicaCount | quote }}
  tag: {{ .Values.image.tag | quote }}
  kube: {{ .Capabilities.KubeVersion.Version | quote }}
  isUpgrade: {{ .Release.IsUpgrade | quote }}
`))
	mustWrite("templates/NOTES.txt", []byte("Installed {{ .Release.Name }} in {{ .Release.Namespace }}\n"))
	return dir
}

func TestVersionCapabilitiesAndProtocolGuards(t *testing.T) {
	v := dispatchJSON(t, "version", nil)
	if v["ok"] != true {
		t.Fatalf("version failed: %v", v)
	}
	caps := dispatchJSON(t, "capabilities", nil)
	if caps["ok"] != true {
		t.Fatalf("capabilities failed: %v", caps)
	}
	res := caps["result"].(map[string]any)
	if int(res["abiVersion"].(float64)) != 1 {
		t.Fatalf("expected abiVersion=1, got %v", res["abiVersion"])
	}

	// Uniform NUL byte, unpaired surrogate, duplicate key, and unknown field rejection.
	for _, bad := range []string{
		`{"operation":"version","unknown":1}`,
		`{"operation":"version","operation":"version"}`,
		"{\"operation\":\"template\",\"request\":{\"releaseName\":\"a\x00b\"}}",
		`{"operation":"template","request":{"releaseName":"a\u0000b"}}`,
		`{"operation":"template","request":{"releaseName":"\uD800"}}`,
		`{"operation":"version"} trailing`,
	} {
		var out map[string]any
		if err := json.Unmarshal(Dispatch([]byte(bad)), &out); err != nil {
			t.Fatal(err)
		}
		if out["ok"] != false {
			t.Fatalf("expected bad json to fail: %s -> %v", bad, out)
		}
	}
}

func TestChartShowTemplatePackageLintAndValues(t *testing.T) {
	chartDir := makeSampleChartDir(t)

	// Package reproducibly.
	pkgResp := dispatchJSON(t, "package", map[string]any{
		"chartPath":              chartDir,
		"sourceDateEpochSeconds": 1700000000,
	})
	if pkgResp["ok"] != true {
		t.Fatalf("package failed: %v", pkgResp)
	}
	pkg := pkgResp["result"].(map[string]any)
	archiveB64 := pkg["archiveBase64"].(string)
	archiveSHA := pkg["sha256"].(string)

	// Verify binary files/blob.bin preserved exact leading 0xEF 0xBB 0xBF bytes!
	rawTgz, err := base64.StdEncoding.DecodeString(archiveB64)
	if err != nil {
		t.Fatal(err)
	}
	capCheck, err := readChartArchiveBytes(t.Context(), rawTgz, archiveSHA)
	if err != nil {
		t.Fatal(err)
	}
	foundBlob := false
	for _, f := range capCheck.Files {
		if f.Name == "files/blob.bin" {
			foundBlob = true
			if !bytes.Equal(f.Data, []byte{0xEF, 0xBB, 0xBF, 0x00, 0x01, 0x02}) {
				t.Fatalf("binary file corrupted: %x", f.Data)
			}
		}
	}
	if !foundBlob {
		t.Fatal("missing files/blob.bin in packaged archive")
	}

	// Show from IN-MEMORY ARCHIVE_BYTES (no temp file bounce!).
	showResp := dispatchJSON(t, "show", map[string]any{
		"source":  map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": archiveB64, "sha256": archiveSHA},
		"section": "ALL",
	})
	if showResp["ok"] != true {
		t.Fatalf("show failed: %v", showResp)
	}
	showRes := showResp["result"].(map[string]any)
	if !strings.Contains(showRes["chartYaml"].(string), "name: demo") {
		t.Fatalf("unexpected chartYaml: %v", showRes["chartYaml"])
	}
	if len(showRes["crds"].([]any)) != 1 {
		t.Fatalf("expected 1 CRD, got %v", showRes["crds"])
	}

	// Template from IN-MEMORY ARCHIVE_BYTES with layered YAML + Map + strvals + custom KubeVersion + CRDs!
	tmplResp := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": archiveB64, "sha256": archiveSHA},
		"releaseName": "demo-rel",
		"namespace":   "prod",
		"values": map[string]any{
			"yaml":      "message: from-yaml\nreplicaCount: 2\n",
			"values":    map[string]any{"replicaCount": 3},
			"set":       []string{"image.tag=v9"},
			"setString": []string{"message=from-set-string"},
		},
		"kubeVersion": "v1.34.0",
		"isUpgrade":   true,
		"includeCrds": true,
	})
	if tmplResp["ok"] != true {
		t.Fatalf("template failed: %v", tmplResp)
	}
	tmpl := tmplResp["result"].(map[string]any)
	manifest := tmpl["manifest"].(string)
	for _, want := range []string{`message: "from-set-string"`, `replicas: "3"`, `tag: "v9"`, `kube: "v1.34.0"`, `isUpgrade: "true"`} {
		if !strings.Contains(manifest, want) {
			t.Fatalf("manifest missing %s:\n%s", want, manifest)
		}
	}
	if !strings.Contains(tmpl["notes"].(string), "Installed demo-rel in prod") {
		t.Fatalf("unexpected notes: %v", tmpl["notes"])
	}
	if len(tmpl["crds"].([]any)) != 1 {
		t.Fatalf("expected 1 CRD in template result")
	}

	// CoalesceValues & ValidateValues.
	coalResp := dispatchJSON(t, "coalesceValues", map[string]any{
		"source": map[string]any{"type": "DIRECTORY", "path": chartDir},
		"values": map[string]any{"set": []string{"replicaCount=5"}},
	})
	if coalResp["ok"] != true {
		t.Fatalf("coalesceValues failed: %v", coalResp)
	}
	if int(coalResp["result"].(map[string]any)["values"].(map[string]any)["replicaCount"].(float64)) != 5 {
		t.Fatalf("unexpected coalesced replicaCount: %v", coalResp)
	}

	badValResp := dispatchJSON(t, "validateValues", map[string]any{
		"source": map[string]any{"type": "DIRECTORY", "path": chartDir},
		"values": map[string]any{"values": map[string]any{"replicaCount": 0}},
	})
	if badValResp["ok"] != true || badValResp["result"].(map[string]any)["valid"] != false {
		t.Fatalf("expected schema validation failure: %v", badValResp)
	}

	// Lint must return real actionable diagnostic messages (NOT 5 useless boilerplate strings)
	// and must scrub private scratch directory paths!
	brokenDir := t.TempDir()
	_ = os.WriteFile(filepath.Join(brokenDir, "Chart.yaml"), []byte("apiVersion: v2\nname: bad\n"), 0600)
	lintResp := dispatchJSON(t, "lint", map[string]any{
		"source":    map[string]any{"type": "DIRECTORY", "path": brokenDir},
		"namespace": "default",
		"strict":    true,
	})
	if lintResp["ok"] != true {
		t.Fatalf("lint call failed: %v", lintResp)
	}
	lintRes := lintResp["result"].(map[string]any)
	if lintRes["passed"] != false {
		t.Fatalf("expected lint to fail on missing version: %v", lintRes)
	}
	foundActionable := false
	for _, rawDiag := range lintRes["diagnostics"].([]any) {
		d := rawDiag.(map[string]any)
		msg := d["message"].(string)
		if strings.Contains(strings.ToLower(msg), "version") {
			foundActionable = true
		}
		if strings.Contains(msg, "helm-sdk-") {
			t.Fatalf("lint leaked scratch directory path: %s", msg)
		}
	}
	if !foundActionable {
		t.Fatalf("expected actionable version lint message, got: %v", lintRes["diagnostics"])
	}
}

// P0 Regression: real-world community/bsdtar .tgz archives with TypeDir, 0755 mode,
// non-zero Uid/Gid/Uname/Gname, ./ prefixes, and LIBARCHIVE PAX headers must load cleanly.
func TestRealWorldTarArchiveCompatibility(t *testing.T) {
	var buf bytes.Buffer
	gz := gzip.NewWriter(&buf)
	tw := tar.NewWriter(gz)
	now := time.Unix(1700000000, 0)
	entries := []struct {
		name     string
		typeflag byte
		mode     int64
		body     string
		pax      map[string]string
	}{
		{"./community/", tar.TypeDir, 0755, "", map[string]string{"LIBARCHIVE.xattr.com.apple.quarantine": "test"}},
		{"./community/Chart.yaml", tar.TypeReg, 0644, "apiVersion: v2\nname: community\nversion: 0.1.0\n", nil},
		{"./community/templates/", tar.TypeDir, 0755, "", nil},
		{"./community/templates/cm.yaml", tar.TypeReg, 0755, "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: comm-cm\ndata:\n  ok: 'yes'\n", nil},
	}
	for _, e := range entries {
		hdr := &tar.Header{
			Name:       e.name,
			Typeflag:   e.typeflag,
			Mode:       e.mode,
			Size:       int64(len(e.body)),
			Uid:        1000,
			Gid:        1000,
			Uname:      "builder",
			Gname:      "staff",
			ModTime:    now,
			PAXRecords: e.pax,
		}
		if err := tw.WriteHeader(hdr); err != nil {
			t.Fatal(err)
		}
		if len(e.body) > 0 {
			if _, err := tw.Write([]byte(e.body)); err != nil {
				t.Fatal(err)
			}
		}
	}
	if err := tw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := gz.Close(); err != nil {
		t.Fatal(err)
	}
	b64 := base64.StdEncoding.EncodeToString(buf.Bytes())
	resp := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": b64},
		"releaseName": "comm",
		"namespace":   "default",
	})
	if resp["ok"] != true {
		t.Fatalf("real-world community tar archive failed template: %v", resp)
	}
	if !strings.Contains(resp["result"].(map[string]any)["manifest"].(string), "comm-cm") {
		t.Fatalf("unexpected manifest: %v", resp)
	}
}

func TestRuntimeCapabilitiesAndFeatureFlags(t *testing.T) {
	capsResp := dispatchJSON(t, "capabilities", nil)
	if capsResp["ok"] != true {
		t.Fatalf("capabilities failed: %v", capsResp)
	}
	res := capsResp["result"].(map[string]any)
	opsAny := res["operations"].([]any)
	if len(opsAny) != 46 {
		t.Fatalf("expected 46 operations, got %d: %v", len(opsAny), opsAny)
	}
	ops := make([]string, 0, len(opsAny))
	for _, o := range opsAny {
		ops = append(ops, o.(string))
	}
	if !slices.Contains(ops, "listOciReferrers") {
		t.Fatalf("missing listOciReferrers in capabilities: %v", ops)
	}
	featsAny := res["features"].([]any)
	feats := make([]string, 0, len(featsAny))
	for _, f := range featsAny {
		feats = append(feats, f.(string))
	}
	for _, expected := range []string{
		"OCI_CHART_ANNOTATIONS",
		"OCI_REFERRERS",
		"REPOSITORY_AND_OCI_MTLS",
		"GUARDRAIL_FORBIDDEN_METADATA",
		"DRY_RUN_HIDE_SECRET",
		"OPENPGP_MULTI_BLOCK_AND_KEYBOX",
	} {
		if !slices.Contains(feats, expected) {
			t.Fatalf("missing feature %s in capabilities: %v", expected, feats)
		}
	}
}

func TestShowMetadataTemplateSkipTestsShowOnlyGlobAndSetJsonRoot(t *testing.T) {
	chartDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(chartDir, "templates", "sub"), 0700)
	_ = os.MkdirAll(filepath.Join(chartDir, "templates", "tests"), 0700)
	_ = os.WriteFile(filepath.Join(chartDir, "Chart.yaml"), []byte(
		"apiVersion: v2\nname: metaapp\nversion: 2.0.0\nappVersion: 9.1.0\ntype: application\n"+
			"description: Structured metadata chart\nkeywords:\n- web\n- demo\n"+
			"maintainers:\n- name: Ops\n  email: ops@example.com\n"+
			"dependencies:\n- name: redis\n  version: '^18.0.0'\n  repository: https://charts.example.com\n  tags:\n  - cache\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "values.yaml"), []byte("nested:\n  count: 1\nflag: false\n"), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "templates", "a.yaml"), []byte(
		"apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-a\ndata:\n  c: {{ .Values.nested.count | quote }}\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "templates", "sub", "b.yaml"), []byte(
		"apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-b\ndata:\n  f: {{ .Values.flag | quote }}\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "templates", "tests", "test-conn.yaml"), []byte(
		"apiVersion: v1\nkind: Pod\nmetadata:\n  name: {{ .Release.Name }}-test\n  annotations:\n    \"helm.sh/hook\": test\nspec:\n  containers:\n  - name: t\n    image: busybox\n",
	), 0600)

	// 1. show returns structured metadata
	showResp := dispatchJSON(t, "show", map[string]any{
		"source":  map[string]any{"type": "DIRECTORY", "path": chartDir},
		"section": "CHART",
	})
	if showResp["ok"] != true {
		t.Fatalf("show failed: %v", showResp)
	}
	meta := showResp["result"].(map[string]any)["metadata"].(map[string]any)
	if meta["name"] != "metaapp" || meta["version"] != "2.0.0" || meta["appVersion"] != "9.1.0" {
		t.Fatalf("unexpected metadata: %v", meta)
	}
	if len(meta["maintainers"].([]any)) != 1 || len(meta["dependencies"].([]any)) != 1 {
		t.Fatalf("expected maintainers and dependencies in metadata: %v", meta)
	}

	// 2. template with skipTests=false includes test hook; skipTests=true omits it
	withTests := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": chartDir},
		"releaseName": "r",
		"namespace":   "default",
	})
	skipTests := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": chartDir},
		"releaseName": "r",
		"namespace":   "default",
		"skipTests":   true,
	})
	if withTests["ok"] != true || skipTests["ok"] != true {
		t.Fatalf("template failed: %v / %v", withTests, skipTests)
	}
	if len(withTests["result"].(map[string]any)["hooks"].([]any)) != 1 {
		t.Fatalf("expected 1 test hook when skipTests=false: %v", withTests["result"])
	}
	if hooks, ok := skipTests["result"].(map[string]any)["hooks"].([]any); ok && len(hooks) != 0 {
		t.Fatalf("expected 0 hooks when skipTests=true, got: %v", hooks)
	}

	// 3. showOnly glob matches templates/sub/*.yaml
	globResp := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": chartDir},
		"releaseName": "r",
		"namespace":   "default",
		"showOnly":    []string{"templates/sub/*.yaml"},
		"values": map[string]any{
			"setJson": []string{`{"nested":{"count":7},"flag":true}`},
		},
	})
	if globResp["ok"] != true {
		t.Fatalf("template showOnly glob + setJson root object failed: %v", globResp)
	}
	manifest := globResp["result"].(map[string]any)["manifest"].(string)
	if !strings.Contains(manifest, "r-b") || strings.Contains(manifest, "r-a") || !strings.Contains(manifest, `f: "true"`) {
		t.Fatalf("unexpected glob/setJson manifest: %s", manifest)
	}

	// 4. coalesceValues with root JSON object in setJson
	coalResp := dispatchJSON(t, "coalesceValues", map[string]any{
		"source": map[string]any{"type": "DIRECTORY", "path": chartDir},
		"values": map[string]any{
			"setJson": []string{`{"nested":{"count":42},"flag":true}`},
		},
	})
	if coalResp["ok"] != true {
		t.Fatalf("coalesceValues with root setJson failed: %v", coalResp)
	}
	vals := coalResp["result"].(map[string]any)["values"].(map[string]any)
	if int(vals["nested"].(map[string]any)["count"].(float64)) != 42 || vals["flag"] != true {
		t.Fatalf("unexpected coalesced values: %v", vals)
	}
}

// P2-03: setFiles wire channel supports up to 2 MiB per file (well past the 64 KiB setLiteral cap)
// while enforcing per-file (2 MiB) and aggregate (8 MiB) limits with INPUT_LIMIT.
func TestValuesSetFilesLimitsAndValidation(t *testing.T) {
	dir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(dir, "templates"), 0700)
	_ = os.WriteFile(filepath.Join(dir, "Chart.yaml"), []byte(
		"apiVersion: v2\nname: setfiles\nversion: 1.0.0\ntype: application\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(dir, "templates", "cm.yaml"), []byte(
		"apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}\ndata:\n  len: {{ len (.Values.blob | default \"\") | quote }}\n",
	), 0600)

	// 100 KiB file (> 64 KiB setLiteral cap) succeeds
	payload100K := strings.Repeat("a", 100*1024)
	ok100 := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": dir},
		"releaseName": "sf",
		"namespace":   "prod",
		"values": map[string]any{
			"setFiles": []map[string]any{{"key": "blob", "content": payload100K}},
		},
	})
	if ok100["ok"] != true || !strings.Contains(ok100["result"].(map[string]any)["manifest"].(string), `len: "102400"`) {
		t.Fatalf("P2-03: expected 100 KiB setFiles to succeed, got: %v", ok100)
	}

	// Exact 2 MiB file succeeds
	payload2M := strings.Repeat("b", maxValuesBytes)
	ok2M := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": dir},
		"releaseName": "sf",
		"namespace":   "prod",
		"values": map[string]any{
			"setFiles": []map[string]any{{"key": "blob", "content": payload2M}},
		},
	})
	if ok2M["ok"] != true || !strings.Contains(ok2M["result"].(map[string]any)["manifest"].(string), `len: "2097152"`) {
		t.Fatalf("P2-03: expected exact 2 MiB setFiles to succeed, got: %v", ok2M)
	}

	// 2 MiB + 1 byte fails with INPUT_LIMIT
	tooBig := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": dir},
		"releaseName": "sf",
		"namespace":   "prod",
		"values": map[string]any{
			"setFiles": []map[string]any{{"key": "blob", "content": payload2M + "x"}},
		},
	})
	if tooBig["ok"] != false || tooBig["error"].(map[string]any)["code"] != "INPUT_LIMIT" {
		t.Fatalf("P2-03: expected >2 MiB setFiles to fail with INPUT_LIMIT, got: %v", tooBig)
	}

	// 5 x 2 MiB (> 8 MiB aggregate) fails with INPUT_LIMIT
	entries := make([]map[string]any, 0, 5)
	for i := range 5 {
		entries = append(entries, map[string]any{"key": fmt.Sprintf("k%d", i), "content": payload2M})
	}
	tooMany := dispatchJSON(t, "template", map[string]any{
		"source":      map[string]any{"type": "DIRECTORY", "path": dir},
		"releaseName": "sf",
		"namespace":   "prod",
		"values":      map[string]any{"setFiles": entries},
	})
	if tooMany["ok"] != false || tooMany["error"].(map[string]any)["code"] != "INPUT_LIMIT" {
		t.Fatalf("P2-03: expected >8 MiB aggregate setFiles to fail with INPUT_LIMIT, got: %v", tooMany)
	}
}

func TestPostRendererNumberPrecisionPassthroughAndNonMapError(t *testing.T) {
	// 1. Int64 > 2^53 precision preserved after mutation.
	pr, _, err := newDeclarativePostRenderer(&postRendererSpec{
		AddLabels: map[string]string{"env": "prod"},
	})
	if err != nil {
		t.Fatalf("newDeclarativePostRenderer failed: %v", err)
	}
	in := "apiVersion: example.io/v1\nkind: Widget\nmetadata:\n  name: w1\nspec:\n  largeId: 9007199254740993\n"
	out, err := pr.Run(bytes.NewBufferString(in))
	if err != nil {
		t.Fatalf("PostRenderer Run failed: %v", err)
	}
	if !strings.Contains(out.String(), "9007199254740993") {
		t.Fatalf("P2-2 regression: int64 > 2^53 lost precision in output:\n%s", out.String())
	}

	// 2. Unmodified document keeps original raw YAML (including comments) untouched.
	prTargeted, _, err := newDeclarativePostRenderer(&postRendererSpec{
		JSONPatches: []manifestPatchRule{{
			Target:    manifestPatchTarget{Kind: "Deployment"},
			PatchJSON: `[{"op":"replace","path":"/spec/replicas","value":3}]`,
		}},
	})
	if err != nil {
		t.Fatalf("newDeclarativePostRenderer failed: %v", err)
	}
	multi := "# keep-comment-verbatim\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: untouched\ndata:\n  z: \"1\"\n  a: \"2\"\n---\napiVersion: apps/v1\nkind: Deployment\nmetadata:\n  name: dep\nspec:\n  replicas: 1\n"
	outMulti, err := prTargeted.Run(bytes.NewBufferString(multi))
	if err != nil {
		t.Fatalf("targeted PostRenderer failed: %v", err)
	}
	if !strings.Contains(outMulti.String(), "# keep-comment-verbatim") {
		t.Fatalf("P2-2 regression: untouched document was rewritten instead of passed through:\n%s", outMulti.String())
	}
	if !strings.Contains(outMulti.String(), "replicas: 3") {
		t.Fatalf("expected Deployment patch to apply:\n%s", outMulti.String())
	}

	// 3. Non-mapping YAML document returns an explicit error instead of being silently dropped.
	if _, err := pr.Run(bytes.NewBufferString("- item1\n- item2\n")); err == nil {
		t.Fatalf("P2-2 regression: expected error on non-mapping YAML sequence document")
	}
}

func TestValuesLayeredNullDeletionMatchesHelm(t *testing.T) {
	dir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(dir, "templates"), 0700)
	_ = os.WriteFile(filepath.Join(dir, "Chart.yaml"), []byte(
		"apiVersion: v2\nname: nullmerge\nversion: 1.0.0\ntype: application\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(dir, "values.yaml"), []byte(
		"greeting: hello\nnested:\n  keep: default-keep\n  drop: default-drop\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(dir, "values.schema.json"), []byte(
		`{"type":"object","properties":{"greeting":{"type":"string"}}}`,
	), 0600)
	_ = os.WriteFile(filepath.Join(dir, "templates", "cm.yaml"), []byte(
		"apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}\ndata:\n  hasGreeting: {{ hasKey .Values \"greeting\" | quote }}\n",
	), 0600)

	cases := []struct {
		name   string
		values map[string]any
	}{
		{
			name:   "singleYamlNull",
			values: map[string]any{"yamlList": []string{"greeting: null\n"}},
		},
		{
			name:   "multiYamlNull",
			values: map[string]any{"yamlList": []string{"greeting: abc\n", "greeting: null\n"}},
		},
		{
			name:   "multiSetJsonRootNull",
			values: map[string]any{"setJson": []string{`{"greeting":"abc"}`, `{"greeting":null}`}},
		},
		{
			name: "yamlThenMapNull",
			values: map[string]any{
				"yamlList": []string{"greeting: abc\n"},
				"values":   map[string]any{"greeting": nil},
			},
		},
		{
			name: "yamlThenSetJsonRootNull",
			values: map[string]any{
				"yamlList": []string{"greeting: abc\n"},
				"setJson":  []string{`{"greeting":null}`},
			},
		},
		{
			name: "mapThenSetNull",
			values: map[string]any{
				"values": map[string]any{"greeting": "abc"},
				"set":    []string{"greeting=null"},
			},
		},
		{
			name: "yamlThenSetJsonKeyNull",
			values: map[string]any{
				"yamlList": []string{"greeting: abc\n"},
				"setJson":  []string{"greeting=null"},
			},
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			coal := dispatchJSON(t, "coalesceValues", map[string]any{
				"source": map[string]any{"type": "DIRECTORY", "path": dir},
				"values": tc.values,
			})
			if coal["ok"] != true {
				t.Fatalf("coalesceValues failed: %v", coal)
			}
			vals := coal["result"].(map[string]any)["values"].(map[string]any)
			if _, exists := vals["greeting"]; exists {
				t.Fatalf("expected greeting to be deleted by explicit null, got: %v", vals)
			}
			// Template with optional string schema for greeting must also succeed after coalescing null.
			tmpl := dispatchJSON(t, "template", map[string]any{
				"source":      map[string]any{"type": "DIRECTORY", "path": dir},
				"releaseName": "nulltest",
				"namespace":   "default",
				"values":      tc.values,
			})
			if tmpl["ok"] != true {
				t.Fatalf("template with nullified optional schema field failed: %v", tmpl)
			}
			if !strings.Contains(tmpl["result"].(map[string]any)["manifest"].(string), `hasGreeting: "false"`) {
				t.Fatalf("expected template hasGreeting=false, got: %v", tmpl["result"])
			}
		})
	}

	// Nested key nullification across mixed YAML + Map + root setJson preserves sibling keys.
	nestedCoal := dispatchJSON(t, "coalesceValues", map[string]any{
		"source": map[string]any{"type": "DIRECTORY", "path": dir},
		"values": map[string]any{
			"yamlList": []string{"nested:\n  keep: from-yaml\n  drop: from-yaml\n"},
			"values":   map[string]any{"nested": map[string]any{"drop": "from-map"}},
			"setJson":  []string{`{"nested":{"drop":null}}`},
		},
	})
	if nestedCoal["ok"] != true {
		t.Fatalf("nested coalesceValues failed: %v", nestedCoal)
	}
	nested := nestedCoal["result"].(map[string]any)["values"].(map[string]any)["nested"].(map[string]any)
	if nested["keep"] != "from-yaml" {
		t.Fatalf("expected nested.keep=from-yaml, got: %v", nested)
	}
	if _, exists := nested["drop"]; exists {
		t.Fatalf("expected nested.drop to be removed by explicit null, got: %v", nested)
	}

	// Whole nested table nullified across layers removes entire nested map.
	wholeTable := dispatchJSON(t, "coalesceValues", map[string]any{
		"source": map[string]any{"type": "DIRECTORY", "path": dir},
		"values": map[string]any{
			"yamlList": []string{"nested:\n  keep: x\n", "nested: null\n"},
		},
	})
	if wholeTable["ok"] != true {
		t.Fatalf("whole-table null coalesceValues failed: %v", wholeTable)
	}
	if _, exists := wholeTable["result"].(map[string]any)["values"].(map[string]any)["nested"]; exists {
		t.Fatalf("expected nested table to be deleted, got: %v", wholeTable["result"])
	}

	// Also verify template skipSchemaValidation=true genuinely bypasses schema validation.
	skipSchema := dispatchJSON(t, "template", map[string]any{
		"source":               map[string]any{"type": "DIRECTORY", "path": dir},
		"releaseName":          "skipsch",
		"namespace":            "default",
		"skipSchemaValidation": true,
		"values":               map[string]any{"values": map[string]any{"greeting": 123}},
	})
	if skipSchema["ok"] != true {
		t.Fatalf("expected template with skipSchemaValidation=true to succeed, got: %v", skipSchema)
	}
}

func TestValuesOverridePrecedenceMatchesOfficialHelm(t *testing.T) {
	// Cross-check directly against official Helm v4.3.3 pkg/cli/values.Options.MergeValues:
	// -f/--values -> --set-json -> --set -> --set-string -> --set-file -> --set-literal
	helmOpts := helmvalues.Options{
		JSONValues:   []string{`{"n":"json"}`},
		StringValues: []string{"n=string"},
	}
	helmMerged, err := helmOpts.MergeValues(nil)
	if err != nil {
		t.Fatalf("official Helm MergeValues failed: %v", err)
	}
	if helmMerged["n"] != "string" {
		t.Fatalf("unexpected official Helm result: %v", helmMerged)
	}

	dir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(dir, "templates"), 0700)
	_ = os.WriteFile(filepath.Join(dir, "Chart.yaml"), []byte(
		"apiVersion: v2\nname: prec\nversion: 1.0.0\ntype: application\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(dir, "values.yaml"), []byte("\"n\": default\n"), 0600)

	check := func(name string, values map[string]any, want any) {
		t.Helper()
		t.Run(name, func(t *testing.T) {
			resp := dispatchJSON(t, "coalesceValues", map[string]any{
				"source": map[string]any{"type": "DIRECTORY", "path": dir},
				"values": values,
			})
			if resp["ok"] != true {
				t.Fatalf("coalesceValues failed: %v", resp)
			}
			got := resp["result"].(map[string]any)["values"].(map[string]any)["n"]
			if got != want {
				t.Fatalf("got n=%v (%T), want %v (%T)", got, got, want, want)
			}
		})
	}

	check("yamlOverDefault", map[string]any{"yamlList": []string{"\"n\": yaml1\n", "\"n\": yaml2\n"}}, "yaml2")
	check("mapOverYaml", map[string]any{"yamlList": []string{"\"n\": yaml\n"}, "values": map[string]any{"n": "map"}}, "map")
	check("setJsonOverMap", map[string]any{"values": map[string]any{"n": "map"}, "setJson": []string{`{"n":"json1"}`, `{"n":"json2"}`}}, "json2")
	check("setOverSetJsonRoot", map[string]any{"setJson": []string{`{"n":"json"}`}, "set": []string{"n=set1", "n=set2"}}, "set2")
	check("setOverSetJsonKeyVal", map[string]any{"setJson": []string{`n="json"`}, "set": []string{"n=set"}}, "set")
	check("setStringOverSetAndSetJson", map[string]any{"setJson": []string{`{"n":"json"}`}, "set": []string{"n=set"}, "setString": []string{"n=str1", "n=str2"}}, "str2")
	check("setFileOverSetString", map[string]any{"setString": []string{"n=str"}, "setFiles": []map[string]any{{"key": "n", "content": "file1"}, {"key": "n", "content": "file2"}}}, "file2")
	check("setLiteralOverSetFile", map[string]any{
		"setJson":    []string{`{"n":"json"}`},
		"set":        []string{"n=set"},
		"setString":  []string{"n=str"},
		"setFiles":   []map[string]any{{"key": "n", "content": "file"}},
		"setLiteral": []string{"n=lit1", "n=lit2"},
	}, "lit2")
}
