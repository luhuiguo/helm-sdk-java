// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"encoding/base64"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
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
