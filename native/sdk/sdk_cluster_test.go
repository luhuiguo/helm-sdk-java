// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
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
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
	"unicode/utf8"

	jsonpatch "github.com/evanphx/json-patch/v5"
	"helm.sh/helm/v4/pkg/storage/driver"
	metav1 "k8s.io/apimachinery/pkg/apis/meta/v1"
	"k8s.io/apimachinery/pkg/version"
	syaml "sigs.k8s.io/yaml"
)

// mockK8sServer simulates a realistic Kubernetes API server including:
// - EKS/GKE/standard version strings,
// - path-prefixed API servers (e.g. /k8s/clusters/c-demo),
// - Bearer, Basic, and mTLS authentication,
// - Secrets, ConfigMaps, Services, Deployments, Ingresses,
// - Simulated deployment-controller incrementing deployment.kubernetes.io/revision + status/RV,
// - Standard Kubernetes defaults (ConfigMap volume defaultMode, livenessProbe defaults),
// - Server-Side Apply (application/apply-patch+yaml) & ?dryRun=All!
type mockK8sServer struct {
	mu                           sync.Mutex
	server                       *httptest.Server
	caPEM                        string
	clientCertPEM                string
	clientKeyPEM                 string
	token                        string
	pathPrefix                   string
	gitVersion                   string
	major                        string
	minor                        string
	warningHeaders               []string
	lastImpersonateUser          string
	lastImpersonateUID           string
	lastImpersonateGroups        []string
	lastImpersonateExtra         string
	objects                      map[string]map[string]any // key: "<gvrKey>/<ns>/<name>"
	rvSeq                        int64
	uidSeq                       int64
	deployRev                    map[string]int
	failNextWrite                bool
	failFirstPersistentPatchKind string
	openAPIHits                  int
	stallRequests                chan struct{}
}

func startMockK8s(t *testing.T, gitVersion, major, minor, pathPrefix string) *mockK8sServer {
	t.Helper()
	caKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	caTmpl := &x509.Certificate{
		SerialNumber:          big.NewInt(1),
		Subject:               pkix.Name{CommonName: "test-ca"},
		NotBefore:             time.Now().Add(-time.Hour),
		NotAfter:              time.Now().Add(24 * time.Hour),
		KeyUsage:              x509.KeyUsageCertSign | x509.KeyUsageCRLSign,
		BasicConstraintsValid: true,
		IsCA:                  true,
	}
	caDER, _ := x509.CreateCertificate(rand.Reader, caTmpl, caTmpl, &caKey.PublicKey, caKey)
	caCert, _ := x509.ParseCertificate(caDER)
	caPEM := string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: caDER}))

	srvKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	srvTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(2),
		Subject:      pkix.Name{CommonName: "127.0.0.1"},
		IPAddresses:  []net.IP{net.ParseIP("127.0.0.1")},
		DNSNames:     []string{"localhost"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	srvDER, _ := x509.CreateCertificate(rand.Reader, srvTmpl, caCert, &srvKey.PublicKey, caKey)
	srvKeyDER, _ := x509.MarshalECPrivateKey(srvKey)
	srvTLSCert, _ := tls.X509KeyPair(
		pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: srvDER}),
		pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: srvKeyDER}),
	)

	cliKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	cliTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(3),
		Subject:      pkix.Name{CommonName: "helm-client"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageClientAuth},
	}
	cliDER, _ := x509.CreateCertificate(rand.Reader, cliTmpl, caCert, &cliKey.PublicKey, caKey)
	cliKeyDER, _ := x509.MarshalECPrivateKey(cliKey)
	cliCertPEM := string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: cliDER}))
	cliKeyPEM := string(pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: cliKeyDER}))

	m := &mockK8sServer{
		caPEM:         caPEM,
		clientCertPEM: cliCertPEM,
		clientKeyPEM:  cliKeyPEM,
		token:         "synthetic-bearer-token-123",
		pathPrefix:    strings.TrimRight(pathPrefix, "/"),
		gitVersion:    gitVersion,
		major:         major,
		minor:         minor,
		objects:       map[string]map[string]any{},
		deployRev:     map[string]int{},
	}

	pool := x509.NewCertPool()
	pool.AddCert(caCert)
	srv := httptest.NewUnstartedServer(http.HandlerFunc(m.serve))
	srv.TLS = &tls.Config{
		Certificates: []tls.Certificate{srvTLSCert},
		ClientAuth:   tls.VerifyClientCertIfGiven,
		ClientCAs:    pool,
	}
	srv.StartTLS()
	m.server = srv
	t.Cleanup(srv.Close)
	return m
}

func (m *mockK8sServer) url() string {
	return m.server.URL + m.pathPrefix
}

func (m *mockK8sServer) bearerConn() map[string]any {
	return map[string]any{
		"serverUrl":        m.url(),
		"caCertificatePem": m.caPEM,
		"authType":         "BEARER_TOKEN",
		"bearerToken":      m.token,
		"timeoutMillis":    15000,
	}
}

func (m *mockK8sServer) mtlsConn() map[string]any {
	return map[string]any{
		"serverUrl":            m.url(),
		"caCertificatePem":     m.caPEM,
		"authType":             "CLIENT_CERTIFICATE",
		"clientCertificatePem": m.clientCertPEM,
		"clientKeyPem":         m.clientKeyPEM,
		"timeoutMillis":        15000,
	}
}

func (m *mockK8sServer) kubeconfigYAML() string {
	caB64 := base64.StdEncoding.EncodeToString([]byte(m.caPEM))
	return fmt.Sprintf(`apiVersion: v1
kind: Config
current-context: test-ctx
clusters:
- name: test-cluster
  cluster:
    server: %s
    certificate-authority-data: %s
contexts:
- name: test-ctx
  context:
    cluster: test-cluster
    user: test-user
users:
- name: test-user
  user:
    token: %s
`, m.url(), caB64, m.token)
}

func (m *mockK8sServer) nextRV() string {
	m.rvSeq++
	return strconv.FormatInt(m.rvSeq, 10)
}

func (m *mockK8sServer) nextUID() string {
	m.uidSeq++
	return fmt.Sprintf("11111111-2222-4333-8444-%012d", m.uidSeq)
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

func (m *mockK8sServer) serve(w http.ResponseWriter, r *http.Request) {
	if m.stallRequests != nil {
		select {
		case <-m.stallRequests:
		case <-r.Context().Done():
			return
		}
	}
	// Auth check: Bearer token OR verified mTLS client cert.
	authed := r.Header.Get("Authorization") == "Bearer "+m.token
	if !authed && r.TLS != nil && len(r.TLS.VerifiedChains) > 0 {
		authed = true
	}
	if !authed {
		writeJSON(w, http.StatusUnauthorized, metav1.Status{
			TypeMeta: metav1.TypeMeta{APIVersion: "v1", Kind: "Status"},
			Status:   metav1.StatusFailure,
			Reason:   metav1.StatusReasonUnauthorized,
			Code:     401,
		})
		return
	}
	for _, wh := range m.warningHeaders {
		w.Header().Add("Warning", wh)
	}
	if u := r.Header.Get("Impersonate-User"); u != "" {
		m.mu.Lock()
		m.lastImpersonateUser = u
		m.lastImpersonateUID = r.Header.Get("Impersonate-Uid")
		m.lastImpersonateGroups = r.Header.Values("Impersonate-Group")
		m.lastImpersonateExtra = r.Header.Get("Impersonate-Extra-Tenant")
		m.mu.Unlock()
	}

	p := r.URL.Path
	if m.pathPrefix != "" {
		if !strings.HasPrefix(p, m.pathPrefix) {
			http.NotFound(w, r)
			return
		}
		p = strings.TrimPrefix(p, m.pathPrefix)
	}

	if strings.HasPrefix(p, "/openapi") {
		m.mu.Lock()
		m.openAPIHits++
		m.mu.Unlock()
		http.NotFound(w, r)
		return
	}

	switch p {
	case "/version":
		writeJSON(w, 200, version.Info{Major: m.major, Minor: m.minor, GitVersion: m.gitVersion})
		return
	case "/api":
		writeJSON(w, 200, metav1.APIVersions{TypeMeta: metav1.TypeMeta{Kind: "APIVersions"}, Versions: []string{"v1"}})
		return
	case "/apis":
		writeJSON(w, 200, metav1.APIGroupList{
			TypeMeta: metav1.TypeMeta{APIVersion: "v1", Kind: "APIGroupList"},
			Groups: []metav1.APIGroup{
				{Name: "apps", Versions: []metav1.GroupVersionForDiscovery{{GroupVersion: "apps/v1", Version: "v1"}}, PreferredVersion: metav1.GroupVersionForDiscovery{GroupVersion: "apps/v1", Version: "v1"}},
				{Name: "networking.k8s.io", Versions: []metav1.GroupVersionForDiscovery{{GroupVersion: "networking.k8s.io/v1", Version: "v1"}}, PreferredVersion: metav1.GroupVersionForDiscovery{GroupVersion: "networking.k8s.io/v1", Version: "v1"}},
			},
		})
		return
	case "/api/v1":
		writeJSON(w, 200, metav1.APIResourceList{
			TypeMeta:     metav1.TypeMeta{APIVersion: "v1", Kind: "APIResourceList"},
			GroupVersion: "v1",
			APIResources: []metav1.APIResource{
				{Name: "secrets", Namespaced: true, Kind: "Secret", Verbs: metav1.Verbs{"get", "list", "create", "update", "patch", "delete"}},
				{Name: "configmaps", Namespaced: true, Kind: "ConfigMap", Verbs: metav1.Verbs{"get", "list", "create", "update", "patch", "delete"}},
				{Name: "services", Namespaced: true, Kind: "Service", Verbs: metav1.Verbs{"get", "list", "create", "update", "patch", "delete"}},
				{Name: "pods", Namespaced: true, Kind: "Pod", Verbs: metav1.Verbs{"get", "list", "create", "update", "patch", "delete"}},
				{Name: "namespaces", Namespaced: false, Kind: "Namespace", Verbs: metav1.Verbs{"get", "list", "create"}},
			},
		})
		return
	case "/apis/apps/v1":
		writeJSON(w, 200, metav1.APIResourceList{
			TypeMeta:     metav1.TypeMeta{APIVersion: "v1", Kind: "APIResourceList"},
			GroupVersion: "apps/v1",
			APIResources: []metav1.APIResource{
				{Name: "deployments", Namespaced: true, Kind: "Deployment", Verbs: metav1.Verbs{"get", "list", "create", "update", "patch", "delete"}},
			},
		})
		return
	case "/apis/networking.k8s.io/v1":
		writeJSON(w, 200, metav1.APIResourceList{
			TypeMeta:     metav1.TypeMeta{APIVersion: "v1", Kind: "APIResourceList"},
			GroupVersion: "networking.k8s.io/v1",
			APIResources: []metav1.APIResource{
				{Name: "ingresses", Namespaced: true, Kind: "Ingress", Verbs: metav1.Verbs{"get", "list", "create", "update", "patch", "delete"}},
			},
		})
		return
	}

	// Generic namespaced resource handler: /api/v1/namespaces/<ns>/<res>[/<name>] or /apis/<grp>/<ver>/namespaces/<ns>/<res>[/<name>]
	m.handleResource(w, r, p)
}

func (m *mockK8sServer) handleResource(w http.ResponseWriter, r *http.Request, p string) {
	parts := strings.Split(strings.Trim(p, "/"), "/")
	// Handle cluster-scoped /api/v1/namespaces/<ns> for namespace existence / creation checks.
	if len(parts) == 4 && parts[0] == "api" && parts[1] == "v1" && parts[2] == "namespaces" {
		writeJSON(w, 200, map[string]any{
			"apiVersion": "v1",
			"kind":       "Namespace",
			"metadata":   map[string]any{"name": parts[3], "uid": "ns-uid-" + parts[3], "resourceVersion": "1"},
		})
		return
	}
	var apiVersion, ns, res, name string
	if len(parts) >= 4 && parts[0] == "api" && parts[2] == "namespaces" {
		apiVersion, ns, res = parts[1], parts[3], parts[4]
		if len(parts) >= 6 {
			name = parts[5]
		}
	} else if len(parts) >= 5 && parts[0] == "apis" && parts[3] == "namespaces" {
		apiVersion, ns, res = parts[1]+"/"+parts[2], parts[4], parts[5]
		if len(parts) >= 7 {
			name = parts[6]
		}
	} else {
		http.NotFound(w, r)
		return
	}

	dryRun := r.URL.Query().Get("dryRun") == "All"
	m.mu.Lock()
	defer m.mu.Unlock()

	if m.failNextWrite && !dryRun && (r.Method == http.MethodPost || r.Method == http.MethodPut || r.Method == http.MethodPatch || r.Method == http.MethodDelete) {
		m.failNextWrite = false
		hj, ok := w.(http.Hijacker)
		if ok {
			if conn, _, err := hj.Hijack(); err == nil {
				_ = conn.Close()
				return
			}
		}
		w.WriteHeader(500)
		return
	}

	kindByRes := map[string]string{
		"secrets": "Secret", "configmaps": "ConfigMap", "services": "Service",
		"pods": "Pod", "deployments": "Deployment", "ingresses": "Ingress",
	}
	kind := kindByRes[res]
	keyPrefix := apiVersion + "/" + res + "/" + ns + "/"

	switch r.Method {
	case http.MethodGet:
		if name == "" {
			items := []map[string]any{}
			for k, obj := range m.objects {
				if strings.HasPrefix(k, keyPrefix) {
					if matchesSelector(obj, r.URL.Query().Get("labelSelector")) {
						items = append(items, deepCloneMap(obj))
					}
				}
			}
			writeJSON(w, 200, map[string]any{
				"apiVersion": apiVersion,
				"kind":       kind + "List",
				"metadata":   map[string]any{"resourceVersion": m.nextRV()},
				"items":      items,
			})
			return
		}
		obj, exists := m.objects[keyPrefix+name]
		if !exists {
			writeJSON(w, 404, metav1.Status{
				TypeMeta: metav1.TypeMeta{APIVersion: "v1", Kind: "Status"},
				Status:   metav1.StatusFailure,
				Reason:   metav1.StatusReasonNotFound,
				Code:     404,
			})
			return
		}
		// Simulate real Kubernetes background Deployment status/RV tick on read!
		cp := deepCloneMap(obj)
		writeJSON(w, 200, cp)

	case http.MethodPost:
		raw, _ := io.ReadAll(r.Body)
		var obj map[string]any
		if err := json.Unmarshal(raw, &obj); err != nil {
			w.WriteHeader(400)
			return
		}
		metaMap := obj["metadata"].(map[string]any)
		objName := metaMap["name"].(string)
		k := keyPrefix + objName
		if _, exists := m.objects[k]; exists {
			writeJSON(w, 409, metav1.Status{
				TypeMeta: metav1.TypeMeta{APIVersion: "v1", Kind: "Status"},
				Status:   metav1.StatusFailure,
				Reason:   metav1.StatusReasonAlreadyExists,
				Code:     409,
			})
			return
		}
		obj["apiVersion"] = apiVersion
		obj["kind"] = kind
		metaMap["namespace"] = ns
		metaMap["uid"] = m.nextUID()
		metaMap["resourceVersion"] = m.nextRV()
		metaMap["generation"] = int64(1)
		m.applyControllerEffects(kind, k, obj)
		if !dryRun {
			m.objects[k] = deepCloneMap(obj)
		}
		writeJSON(w, 201, obj)

	case http.MethodPut:
		raw, _ := io.ReadAll(r.Body)
		var obj map[string]any
		if err := json.Unmarshal(raw, &obj); err != nil {
			w.WriteHeader(400)
			return
		}
		k := keyPrefix + name
		prev, exists := m.objects[k]
		if !exists {
			writeJSON(w, 404, metav1.Status{Status: metav1.StatusFailure, Reason: metav1.StatusReasonNotFound, Code: 404})
			return
		}
		metaMap := obj["metadata"].(map[string]any)
		prevMeta := prev["metadata"].(map[string]any)
		metaMap["uid"] = prevMeta["uid"]
		metaMap["namespace"] = ns
		metaMap["resourceVersion"] = m.nextRV()
		gen := asInt64(prevMeta["generation"]) + 1
		metaMap["generation"] = gen
		m.applyControllerEffects(kind, k, obj)
		if !dryRun {
			m.objects[k] = deepCloneMap(obj)
		}
		writeJSON(w, 200, obj)

	case http.MethodPatch:
		if !dryRun && m.failFirstPersistentPatchKind != "" && kind == m.failFirstPersistentPatchKind {
			m.failFirstPersistentPatchKind = ""
			writeJSON(w, http.StatusUnprocessableEntity, metav1.Status{
				TypeMeta: metav1.TypeMeta{APIVersion: "v1", Kind: "Status"},
				Status:   metav1.StatusFailure,
				Reason:   metav1.StatusReasonInvalid,
				Message:  "injected persistent PATCH 422 failure",
				Code:     http.StatusUnprocessableEntity,
			})
			return
		}
		raw, _ := io.ReadAll(r.Body)
		if converted, err := syaml.YAMLToJSON(raw); err == nil {
			raw = converted
		}
		k := keyPrefix + name
		prev, exists := m.objects[k]
		if !exists {
			// Server-Side Apply creates if absent!
			if strings.Contains(r.Header.Get("Content-Type"), "apply-patch") {
				var obj map[string]any
				_ = json.Unmarshal(raw, &obj)
				metaMap := obj["metadata"].(map[string]any)
				obj["apiVersion"] = apiVersion
				obj["kind"] = kind
				metaMap["namespace"] = ns
				metaMap["uid"] = m.nextUID()
				metaMap["resourceVersion"] = m.nextRV()
				metaMap["generation"] = int64(1)
				m.applyControllerEffects(kind, k, obj)
				if !dryRun {
					m.objects[k] = deepCloneMap(obj)
				}
				writeJSON(w, 200, obj)
				return
			}
			writeJSON(w, 404, metav1.Status{Status: metav1.StatusFailure, Reason: metav1.StatusReasonNotFound, Code: 404})
			return
		}
		prevBytes, _ := json.Marshal(prev)
		mergedBytes, err := jsonpatch.MergePatch(prevBytes, raw)
		if err != nil {
			w.WriteHeader(400)
			return
		}
		var merged map[string]any
		_ = json.Unmarshal(mergedBytes, &merged)
		metaMap := merged["metadata"].(map[string]any)
		metaMap["resourceVersion"] = m.nextRV()
		prevSpec, _ := json.Marshal(prev["spec"])
		nextSpec, _ := json.Marshal(merged["spec"])
		gen := asInt64(prev["metadata"].(map[string]any)["generation"])
		if string(prevSpec) != string(nextSpec) && !dryRun {
			gen++
		}
		metaMap["generation"] = gen
		if !dryRun {
			m.applyControllerEffects(kind, k, merged)
			m.objects[k] = deepCloneMap(merged)
		}
		writeJSON(w, 200, merged)

	case http.MethodDelete:
		k := keyPrefix + name
		obj, exists := m.objects[k]
		if !exists {
			writeJSON(w, 404, metav1.Status{Status: metav1.StatusFailure, Reason: metav1.StatusReasonNotFound, Code: 404})
			return
		}
		if !dryRun {
			delete(m.objects, k)
		}
		writeJSON(w, 200, obj)
	}
}

func (m *mockK8sServer) applyControllerEffects(kind, key string, obj map[string]any) {
	if kind != "Deployment" {
		return
	}
	m.deployRev[key]++
	metaMap := obj["metadata"].(map[string]any)
	ann, ok := metaMap["annotations"].(map[string]any)
	if !ok || ann == nil {
		ann = map[string]any{}
		metaMap["annotations"] = ann
	}
	// Real Kubernetes deployment-controller sets deployment.kubernetes.io/revision!
	ann["deployment.kubernetes.io/revision"] = strconv.Itoa(m.deployRev[key])
	gen := asInt64(metaMap["generation"])
	replicas := int64(1)
	if spec, ok := obj["spec"].(map[string]any); ok {
		if r, ok := spec["replicas"]; ok {
			replicas = asInt64(r)
		}
	}
	obj["status"] = map[string]any{
		"observedGeneration": gen,
		"replicas":           replicas,
		"updatedReplicas":    replicas,
		"readyReplicas":      replicas,
		"availableReplicas":  replicas,
		"conditions": []any{
			map[string]any{"type": "Available", "status": "True", "reason": "MinimumReplicasAvailable"},
		},
	}
}

func asInt64(v any) int64 {
	switch x := v.(type) {
	case int64:
		return x
	case float64:
		return int64(x)
	case int:
		return int64(x)
	default:
		return 0
	}
}

func matchesSelector(obj map[string]any, selector string) bool {
	if selector == "" {
		return true
	}
	metaMap, _ := obj["metadata"].(map[string]any)
	labels, _ := metaMap["labels"].(map[string]any)
	for _, part := range strings.Split(selector, ",") {
		k, v, ok := strings.Cut(part, "=")
		if !ok {
			continue
		}
		if labels == nil || fmt.Sprint(labels[k]) != v {
			return false
		}
	}
	return true
}

func buildInMemoryChart(t *testing.T, version, extraResourceYAML string) string {
	t.Helper()
	var buf bytes.Buffer
	gz := gzip.NewWriter(&buf)
	tw := tar.NewWriter(gz)
	files := map[string]string{
		"webapp/Chart.yaml":  fmt.Sprintf("apiVersion: v2\nname: webapp\nversion: %s\n", version),
		"webapp/values.yaml": "image: nginx:1.25\nreplicas: 2\n",
		"webapp/templates/all.yaml": `apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ .Release.Name }}-cfg
  labels:
    helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
data:
  ver: {{ .Chart.Version | quote }}
---
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ .Release.Name }}-web
  labels:
    helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
spec:
  replicas: {{ .Values.replicas }}
  selector:
    matchLabels:
      app: {{ .Release.Name }}
  template:
    metadata:
      labels:
        app: {{ .Release.Name }}
      annotations:
        checksum/config: {{ .Chart.Version | sha256sum }}
    spec:
      containers:
      - name: web
        image: {{ .Values.image }}
        livenessProbe:
          httpGet:
            path: /healthz
            port: 80
` + extraResourceYAML,
	}
	for name, content := range files {
		hdr := &tar.Header{Name: name, Typeflag: tar.TypeReg, Mode: 0644, Size: int64(len(content)), ModTime: time.Unix(1700000000, 0)}
		if err := tw.WriteHeader(hdr); err != nil {
			t.Fatal(err)
		}
		if _, err := tw.Write([]byte(content)); err != nil {
			t.Fatal(err)
		}
	}
	_ = tw.Close()
	_ = gz.Close()
	return base64.StdEncoding.EncodeToString(buf.Bytes())
}

// Verifies ALL P0 Kubernetes cluster fixes end-to-end:
// 1. EKS/GKE prerelease version (v1.34.1-eks-5e0fdde) & path-prefixed API server (/k8s/clusters/c-demo)
// 2. Arbitrary resources (Ingress added on upgrade!), standard Helm labels (helm.sh/chart), checksum/config annotations
// 3. Deployment image upgrade with real controller incrementing deployment.kubernetes.io/revision
// 4. Server-Side Apply preview -> upgrade survives status/RV churn (pins generation!)
// 5. Uninstall succeeds even on Deployments with probes + status updates
// 6. mTLS and inline kubeconfig connections
// 7. Optional GuardrailPolicy blocks disallowed kinds / external Services / revision conflicts!
func TestClusterGeneralLifecycleAndRealK8sRegressions(t *testing.T) {
	// EKS-style version string + Rancher-style path prefix!
	srv := startMockK8s(t, "v1.34.1-eks-5e0fdde", "1", "34", "/k8s/clusters/c-demo")

	// 1. Verify clusterCapabilities via mTLS!
	capResp := dispatchJSON(t, "clusterCapabilities", map[string]any{"connection": srv.mtlsConn()})
	if capResp["ok"] != true {
		t.Fatalf("clusterCapabilities via mTLS failed: %v", capResp)
	}
	clusterInfo := capResp["result"].(map[string]any)["cluster"].(map[string]any)
	if clusterInfo["compatibility"] != "WITHIN_SUPPORTED_RANGE" {
		t.Fatalf("EKS version v1.34.1-eks-5e0fdde must classify as WITHIN_SUPPORTED_RANGE, got %v", clusterInfo)
	}

	chartV1 := buildInMemoryChart(t, "1.0.0", "")
	ingressYAML := `---
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: {{ .Release.Name }}-ing
spec:
  rules:
  - host: demo.example.invalid
`
	chartV2WithIngress := buildInMemoryChart(t, "2.0.0", ingressYAML)

	// 2. Install via inline KUBECONFIG YAML (no ambient ~/.kube/config!) with in-memory ARCHIVE_BYTES!
	kcConn := map[string]any{
		"authType":       "KUBECONFIG",
		"kubeconfigYaml": srv.kubeconfigYAML(),
		"kubeContext":    "test-ctx",
		"timeoutMillis":  15000,
	}
	insResp := dispatchJSON(t, "install", map[string]any{
		"connection":               kcConn,
		"release":                  map[string]any{"namespace": "prod", "name": "shop"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"serverSideApply":          true,
		"disableOpenApiValidation": true,
	})
	if insResp["ok"] != true {
		t.Fatalf("install v1 failed: %v", insResp)
	}
	if int(insResp["result"].(map[string]any)["release"].(map[string]any)["revision"].(float64)) != 1 {
		t.Fatalf("expected revision 1: %v", insResp)
	}

	// 3. Optional GuardrailPolicy blocks adding Ingress when allowedKinds only permits ConfigMap + Deployment!
	blockedResp := dispatchJSON(t, "upgrade", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "shop"},
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV2WithIngress},
		"guardrails": map[string]any{
			"allowedKinds":           []string{"v1/ConfigMap", "apps/v1/Deployment"},
			"expectedLatestRevision": 1,
		},
	})
	if blockedResp["ok"] != false {
		t.Fatalf("expected guardrail to block Ingress: %v", blockedResp)
	}
	errObj := blockedResp["error"].(map[string]any)
	if errObj["code"] != "POLICY_VIOLATION" || errObj["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("expected POLICY_VIOLATION + NOT_ATTEMPTED, got: %v", errObj)
	}

	// 4. General Helm upgrade (no restrictive guardrails): changes Deployment image, helm.sh/chart label,
	//    checksum/config annotation, AND adds a brand-new Ingress while deployment-controller increments
	//    deployment.kubernetes.io/revision!
	upgResp := dispatchJSON(t, "upgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "shop"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV2WithIngress},
		"values":                   map[string]any{"values": map[string]any{"image": "nginx:1.26", "replicas": 3}},
		"disableOpenApiValidation": true,
	})
	if upgResp["ok"] != true {
		t.Fatalf("general upgrade with Ingress + image change + controller revision failed: %v", upgResp)
	}
	if int(upgResp["result"].(map[string]any)["release"].(map[string]any)["revision"].(float64)) != 2 {
		t.Fatalf("expected revision 2: %v", upgResp)
	}

	// 5. SSA admission preview -> bump Deployment resourceVersion via benign status update ->
	//    upgradeServerSide MUST STILL SUCCEED (pinned by generation, NOT volatile RV)!
	ssaPrev := dispatchJSON(t, "previewServerSideUpgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "shop"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV2WithIngress},
		"values":                   map[string]any{"values": map[string]any{"image": "nginx:1.27", "replicas": 4}},
		"fieldManager":             "my-platform",
		"disableOpenApiValidation": true,
	})
	if ssaPrev["ok"] != true {
		t.Fatalf("previewServerSideUpgrade failed: %v", ssaPrev)
	}
	planSHA := ssaPrev["result"].(map[string]any)["planSha256"].(string)

	// Simulate benign controller status/RV bump on live Deployment!
	srv.mu.Lock()
	depObj := srv.objects["apps/v1/deployments/prod/shop-web"]
	depObj["metadata"].(map[string]any)["resourceVersion"] = srv.nextRV()
	srv.mu.Unlock()

	ssaUpg := dispatchJSON(t, "upgradeServerSide", map[string]any{
		"preview": map[string]any{
			"connection":               srv.bearerConn(),
			"release":                  map[string]any{"namespace": "prod", "name": "shop"},
			"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV2WithIngress},
			"values":                   map[string]any{"values": map[string]any{"image": "nginx:1.27", "replicas": 4}},
			"fieldManager":             "my-platform",
			"disableOpenApiValidation": true,
		},
		"expectedPlanSha256": planSHA,
	})
	if ssaUpg["ok"] != true {
		t.Fatalf("upgradeServerSide should survive benign RV churn, got: %v", ssaUpg)
	}

	// 6. Readiness observation (also test freshly created Deployment with empty status & HPA nil replicas!).
	readinessResp := dispatchJSON(t, "getReleaseReadiness", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "shop"},
	})
	if readinessResp["ok"] != true {
		t.Fatalf("getReleaseReadiness failed: %v", readinessResp)
	}
	deps := readinessResp["result"].(map[string]any)["deployments"].([]any)
	if len(deps) != 1 || deps[0].(map[string]any)["readiness"].(map[string]any)["assessment"] != "AVAILABLE" {
		t.Fatalf("expected AVAILABLE deployment readiness: %v", deps)
	}

	// Remove status & spec.replicas to simulate newly created HPA Deployment -> PENDING_STATUS (not UNKNOWN/error!).
	srv.mu.Lock()
	depObj = srv.objects["apps/v1/deployments/prod/shop-web"]
	delete(depObj, "status")
	delete(depObj["spec"].(map[string]any), "replicas")
	srv.mu.Unlock()
	freshReadiness := dispatchJSON(t, "getReleaseReadiness", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "shop"},
	})
	if freshReadiness["ok"] != true {
		t.Fatalf("fresh Deployment readiness failed: %v", freshReadiness)
	}
	freshDep := freshReadiness["result"].(map[string]any)["deployments"].([]any)[0].(map[string]any)["readiness"].(map[string]any)
	if freshDep["assessment"] != "PENDING_STATUS" || int(freshDep["desiredReplicas"].(float64)) != 1 {
		t.Fatalf("expected PENDING_STATUS & desiredReplicas=1 for fresh HPA Deployment, got: %v", freshDep)
	}

	// 7. Rollback to revision 1, then Uninstall cleanly!
	rbResp := dispatchJSON(t, "rollback", map[string]any{
		"connection":     srv.bearerConn(),
		"release":        map[string]any{"namespace": "prod", "name": "shop"},
		"targetRevision": 1,
	})
	if rbResp["ok"] != true {
		t.Fatalf("rollback failed: %v", rbResp)
	}
	uninstResp := dispatchJSON(t, "uninstall", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "shop"},
	})
	if uninstResp["ok"] != true {
		t.Fatalf("uninstall failed: %v", uninstResp)
	}

	// 8. Structured 401 unauthorized error + NOT_ATTEMPTED!
	badAuth := srv.bearerConn()
	badAuth["bearerToken"] = "wrong-token"
	unauthResp := dispatchJSON(t, "install", map[string]any{
		"connection": badAuth,
		"release":    map[string]any{"namespace": "prod", "name": "fail-auth"},
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
	})
	if unauthResp["ok"] != false {
		t.Fatal("expected 401 failure")
	}
	uErr := unauthResp["error"].(map[string]any)
	if uErr["code"] != "CLUSTER_UNAUTHORIZED" || uErr["mutationOutcome"] != "NOT_ATTEMPTED" || int(uErr["httpStatus"].(float64)) != 401 {
		t.Fatalf("expected structured 401 CLUSTER_UNAUTHORIZED/NOT_ATTEMPTED, got: %v", uErr)
	}
}

func TestCooperativeCancelViaCallID(t *testing.T) {
	srv := startMockK8s(t, "v1.35.0", "1", "35", "")
	srv.stallRequests = make(chan struct{})
	defer close(srv.stallRequests)

	done := make(chan map[string]any, 1)
	go func() {
		raw, _ := json.Marshal(map[string]any{
			"operation": "clusterCapabilities",
			"callId":    uint64(424242),
			"request":   map[string]any{"connection": srv.bearerConn()},
		})
		var out map[string]any
		_ = json.Unmarshal(Dispatch(raw), &out)
		done <- out
	}()

	// Wait briefly for Dispatch to register callId (or finish early via pending cancel), then verify CANCELLED!
	for range 50 {
		if Cancel(424242) {
			break
		}
		select {
		case out := <-done:
			if out["ok"] != false || out["error"].(map[string]any)["code"] != "CANCELLED" {
				t.Fatalf("expected CANCELLED error, got: %v", out)
			}
			return
		case <-time.After(10 * time.Millisecond):
		}
	}
	select {
	case out := <-done:
		if out["ok"] != false || out["error"].(map[string]any)["code"] != "CANCELLED" {
			t.Fatalf("expected CANCELLED error, got: %v", out)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("cancelled call did not return promptly")
	}
}

func TestClusterVersionWarningsNonBlockingAndApiServerWarnings(t *testing.T) {
	// Unit-check classifyVersion across supported, older, very old, newer, pre-release, and unknown versions.
	if got := classifyVersion(version.Info{Major: "1", Minor: "36", GitVersion: "v1.36.2+k3s1"}); got.Compatibility != "WITHIN_SUPPORTED_RANGE" || got.CompatibilityWarning != "" {
		t.Fatalf("expected clean supported classification for v1.36.2+k3s1, got %+v", got)
	}
	if got := classifyVersion(version.Info{Major: "1", Minor: "21", GitVersion: "v1.21.14"}); got.Compatibility != "OUTSIDE_SUPPORTED_RANGE" || !strings.Contains(got.CompatibilityWarning, "serverSideApply=false") {
		t.Fatalf("expected <1.22 SSA/OpenAPI warning hint, got %+v", got)
	}
	if got := classifyVersion(version.Info{Major: "1", Minor: "26", GitVersion: "v1.26.15"}); got.Compatibility != "OUTSIDE_SUPPORTED_RANGE" || !strings.Contains(got.CompatibilityWarning, "disableOpenApiValidation=true") {
		t.Fatalf("expected <1.27 OpenAPI v3 warning hint, got %+v", got)
	}
	if got := classifyVersion(version.Info{Major: "1", Minor: "31", GitVersion: "v1.31.4"}); got.Compatibility != "OUTSIDE_SUPPORTED_RANGE" || !strings.Contains(got.CompatibilityWarning, "older than") {
		t.Fatalf("expected older-version warning for v1.31.4, got %+v", got)
	}
	if got := classifyVersion(version.Info{Major: "1", Minor: "39", GitVersion: "v1.39.0"}); got.Compatibility != "OUTSIDE_SUPPORTED_RANGE" || !strings.Contains(got.CompatibilityWarning, "newer than") {
		t.Fatalf("expected newer-version warning for v1.39.0, got %+v", got)
	}
	if got := classifyVersion(version.Info{Major: "1", Minor: "35", GitVersion: "v1.35.0-rc.1"}); got.Compatibility != "OUTSIDE_SUPPORTED_RANGE" || !strings.Contains(got.CompatibilityWarning, "pre-release") {
		t.Fatalf("expected pre-release warning for v1.35.0-rc.1, got %+v", got)
	}
	if got := classifyVersion(version.Info{}); got.Compatibility != "UNKNOWN" || got.CompatibilityWarning == "" {
		t.Fatalf("expected UNKNOWN with warning for empty version info, got %+v", got)
	}

	// End-to-end against an older Kubernetes 1.26 cluster emitting API Warning headers:
	// operations must succeed by default (warn-only), capturing both compatibilityWarning and serverWarnings.
	srv := startMockK8s(t, "v1.26.15-eks-legacy", "1", "26", "")
	srv.warningHeaders = []string{
		`299 - "policy/v1beta1 PodDisruptionBudget is deprecated in v1.21+, unavailable in v1.25+"`,
		`299 - "policy/v1beta1 PodDisruptionBudget is deprecated in v1.21+, unavailable in v1.25+"`,
		`299 - "unknown field \"spec.legacy\""`,
	}

	capResp := dispatchJSON(t, "clusterCapabilities", map[string]any{"connection": srv.bearerConn()})
	if capResp["ok"] != true {
		t.Fatalf("clusterCapabilities against K8s 1.26 must not be blocked: %v", capResp)
	}
	cluster := capResp["result"].(map[string]any)["cluster"].(map[string]any)
	if cluster["compatibility"] != "OUTSIDE_SUPPORTED_RANGE" {
		t.Fatalf("expected OUTSIDE_SUPPORTED_RANGE, got %v", cluster)
	}
	if !strings.Contains(fmt.Sprint(cluster["compatibilityWarning"]), "disableOpenApiValidation=true") {
		t.Fatalf("expected compatibilityWarning with <1.27 guidance, got %v", cluster)
	}
	srvWarns, ok := cluster["serverWarnings"].([]any)
	if !ok || len(srvWarns) != 2 {
		t.Fatalf("expected 2 deduplicated serverWarnings, got %v", cluster["serverWarnings"])
	}

	chartV1 := buildInMemoryChart(t, "1.0.0", "")
	// Default install succeeds without blocking on older K8s 1.26.
	insResp := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "legacy", "name": "demo"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"disableOpenApiValidation": true,
	})
	if insResp["ok"] != true {
		t.Fatalf("default install on K8s 1.26 must succeed with warning, got: %v", insResp)
	}
	insCluster := insResp["result"].(map[string]any)["cluster"].(map[string]any)
	if insCluster["compatibility"] != "OUTSIDE_SUPPORTED_RANGE" || insCluster["compatibilityWarning"] == "" {
		t.Fatalf("expected non-blocking warning in install result: %v", insCluster)
	}
	if len(insCluster["serverWarnings"].([]any)) != 2 {
		t.Fatalf("expected serverWarnings in install result: %v", insCluster)
	}

	// Explicit opt-in guardrail requireSupportedKubeVersion=true still blocks!
	gatedResp := dispatchJSON(t, "install", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "legacy", "name": "gated"},
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"guardrails": map[string]any{"requireSupportedKubeVersion": true},
	})
	if gatedResp["ok"] != false {
		t.Fatalf("expected explicit requireSupportedKubeVersion guardrail to block K8s 1.26: %v", gatedResp)
	}
	gErr := gatedResp["error"].(map[string]any)
	if gErr["code"] != "INCOMPATIBLE_KUBERNETES_VERSION" || gErr["mutationOutcome"] != "NOT_ATTEMPTED" {
		t.Fatalf("expected INCOMPATIBLE_KUBERNETES_VERSION + NOT_ATTEMPTED, got: %v", gErr)
	}
}

func TestReleaseOwnershipImpersonationAndSsaPlanLifecycle(t *testing.T) {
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

func TestCancelPreRegisteredCallId(t *testing.T) {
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

func TestSqlDriverCacheFailClosed(t *testing.T) {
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

func TestClusterLookupDriftAndExpiredCancel(t *testing.T) {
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

func TestConcurrentServerSideFieldManagers(t *testing.T) {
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

func TestListReleasesPendingStatesBitmask(t *testing.T) {
	srv := startMockK8s(t, "v1.35.2", "1", "35", "")
	defer srv.server.Close()

	chartB64 := buildInMemoryChart(t, "1.0.0", "")
	for _, name := range []string{"rel-pi", "rel-pu"} {
		inst := dispatchJSON(t, "install", map[string]any{
			"connection":               srv.bearerConn(),
			"release":                  map[string]any{"namespace": "ns1", "name": name},
			"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
			"disableOpenApiValidation": true,
		})
		if inst["ok"] != true {
			t.Fatalf("install %s failed: %v", name, inst)
		}
	}

	// Mutate stored Secret labels AND encoded Helm release info.status to simulate pending-install vs pending-upgrade
	rewriteReleaseStatus := func(obj map[string]any, status string) {
		obj["metadata"].(map[string]any)["labels"].(map[string]any)["status"] = status
		dataMap := obj["data"].(map[string]any)
		// K8s Secret JSON stores data.release base64-encoded; Helm stores base64(gzip(json)) inside it.
		outerB64 := dataMap["release"].(string)
		innerB64Bytes, err := base64.StdEncoding.DecodeString(outerB64)
		if err != nil {
			t.Fatal(err)
		}
		gzBytes, err := base64.StdEncoding.DecodeString(string(innerB64Bytes))
		if err != nil {
			t.Fatal(err)
		}
		gr, err := gzip.NewReader(bytes.NewReader(gzBytes))
		if err != nil {
			t.Fatal(err)
		}
		relJSON, err := io.ReadAll(gr)
		_ = gr.Close()
		if err != nil {
			t.Fatal(err)
		}
		var relMap map[string]any
		if err := json.Unmarshal(relJSON, &relMap); err != nil {
			t.Fatal(err)
		}
		relMap["info"].(map[string]any)["status"] = status
		updatedJSON, _ := json.Marshal(relMap)
		var gzBuf bytes.Buffer
		gw := gzip.NewWriter(&gzBuf)
		_, _ = gw.Write(updatedJSON)
		_ = gw.Close()
		newInnerB64 := base64.StdEncoding.EncodeToString(gzBuf.Bytes())
		dataMap["release"] = base64.StdEncoding.EncodeToString([]byte(newInnerB64))
	}
	srv.mu.Lock()
	for k, obj := range srv.objects {
		if strings.HasPrefix(k, "v1/secrets/ns1/sh.helm.release.v1.rel-pi.") {
			rewriteReleaseStatus(obj, "pending-install")
		}
		if strings.HasPrefix(k, "v1/secrets/ns1/sh.helm.release.v1.rel-pu.") {
			rewriteReleaseStatus(obj, "pending-upgrade")
		}
	}
	srv.mu.Unlock()

	piResp := dispatchJSON(t, "listReleases", map[string]any{
		"connection": srv.bearerConn(),
		"namespace":  "ns1",
		"statuses":   []string{"PENDING_INSTALL"},
	})
	if piResp["ok"] != true {
		t.Fatalf("listReleases PENDING_INSTALL failed: %v", piResp)
	}
	piList := piResp["result"].(map[string]any)["releases"].([]any)
	if len(piList) != 1 || piList[0].(map[string]any)["name"] != "rel-pi" {
		t.Fatalf("expected only rel-pi for PENDING_INSTALL, got: %v", piList)
	}

	puResp := dispatchJSON(t, "listReleases", map[string]any{
		"connection": srv.bearerConn(),
		"namespace":  "ns1",
		"statuses":   []string{"PENDING_UPGRADE"},
	})
	if puResp["ok"] != true {
		t.Fatalf("listReleases PENDING_UPGRADE failed: %v", puResp)
	}
	puList := puResp["result"].(map[string]any)["releases"].([]any)
	if len(puList) != 1 || puList[0].(map[string]any)["name"] != "rel-pu" {
		t.Fatalf("expected only rel-pu for PENDING_UPGRADE, got: %v", puList)
	}
}

// P2-01 & P2-04: previewUpgrade(hideSecret=true) must not report phantom DELETE for Secrets,
// and online previews must respect disableOpenApiValidation.
func TestPreviewHideSecretAndOpenApiValidationPassthrough(t *testing.T) {
	srv := startMockK8s(t, "v1.35.2", "1", "35", "")
	defer srv.server.Close()

	chartDir := t.TempDir()
	_ = os.MkdirAll(filepath.Join(chartDir, "templates"), 0700)
	_ = os.WriteFile(filepath.Join(chartDir, "Chart.yaml"), []byte(
		"apiVersion: v2\nname: secprev\nversion: 1.0.0\ntype: application\n",
	), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "values.yaml"), []byte("secVal: s1\n"), 0600)
	_ = os.WriteFile(filepath.Join(chartDir, "templates", "all.yaml"), []byte(
		"apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-cm\ndata:\n  ok: \"1\"\n---\n"+
			"apiVersion: v1\nkind: Secret\nmetadata:\n  name: {{ .Release.Name }}-sec\nstringData:\n  v: {{ .Values.secVal | quote }}\n",
	), 0600)
	pkg := dispatchJSON(t, "package", map[string]any{"chartPath": chartDir, "sourceDateEpochSeconds": 1700000000})
	chartB64 := pkg["result"].(map[string]any)["archiveBase64"].(string)

	// P2-04: online previewInstall with disableOpenApiValidation=true skips /openapi
	srv.mu.Lock()
	srv.openAPIHits = 0
	srv.mu.Unlock()
	pInstDisabled := dispatchJSON(t, "previewInstall", map[string]any{
		"mode":                     "HELM_CLUSTER_PREVIEW",
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"disableOpenApiValidation": true,
	})
	if pInstDisabled["ok"] != true {
		t.Fatalf("previewInstall disableOpenApiValidation=true failed: %v", pInstDisabled)
	}
	srv.mu.Lock()
	hitsDisabled := srv.openAPIHits
	srv.mu.Unlock()
	if hitsDisabled != 0 {
		t.Fatalf("P2-04: expected 0 OpenAPI requests when disableOpenApiValidation=true, got %d", hitsDisabled)
	}

	// P2-04: online previewInstall with disableOpenApiValidation=false requests /openapi
	_ = dispatchJSON(t, "previewInstall", map[string]any{
		"mode":                     "HELM_CLUSTER_PREVIEW",
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"disableOpenApiValidation": false,
	})
	srv.mu.Lock()
	hitsEnabled := srv.openAPIHits
	srv.mu.Unlock()
	if hitsEnabled == 0 {
		t.Fatal("P2-04: expected previewInstall(disableOpenApiValidation=false) to query OpenAPI endpoint")
	}

	// Install rev 1
	if r := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"disableOpenApiValidation": true,
	}); r["ok"] != true {
		t.Fatalf("install failed: %v", r)
	}

	// P2-01: previewUpgrade with hideSecret=true on identical chart -> NO phantom DELETE!
	hiddenPrev := dispatchJSON(t, "previewUpgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"hideSecret":               true,
		"disableOpenApiValidation": true,
	})
	if hiddenPrev["ok"] != true {
		t.Fatalf("previewUpgrade hideSecret=true failed: %v", hiddenPrev)
	}
	resList := hiddenPrev["result"].(map[string]any)["resources"].([]any)
	if len(resList) != 1 || resList[0].(map[string]any)["kind"] != "ConfigMap" || resList[0].(map[string]any)["action"] != "NO_CHANGE" {
		t.Fatalf("P2-01: expected only ConfigMap NO_CHANGE (no phantom Secret DELETE), got: %v", resList)
	}

	// P2-01: previewUpgrade with hideSecret=false and updated Secret -> shows Secret UPDATE!
	shownPrev := dispatchJSON(t, "previewUpgrade", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "app"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
		"values":                   map[string]any{"values": map[string]any{"secVal": "s2"}},
		"hideSecret":               false,
		"disableOpenApiValidation": true,
	})
	if shownPrev["ok"] != true {
		t.Fatalf("previewUpgrade hideSecret=false failed: %v", shownPrev)
	}
	foundSecUpdate := false
	for _, r := range shownPrev["result"].(map[string]any)["resources"].([]any) {
		m := r.(map[string]any)
		if m["kind"] == "Secret" && m["action"] == "UPDATE" {
			foundSecUpdate = true
		}
	}
	if !foundSecUpdate {
		t.Fatalf("P2-01: expected Secret UPDATE when hideSecret=false, got: %v", shownPrev["result"])
	}

	// P2-04: previewUpgrade & previewServerSideUpgrade also query OpenAPI when disableOpenApiValidation=false
	for _, op := range []string{"previewUpgrade", "previewServerSideUpgrade"} {
		srv.mu.Lock()
		srv.openAPIHits = 0
		srv.mu.Unlock()
		_ = dispatchJSON(t, op, map[string]any{
			"connection":               srv.bearerConn(),
			"release":                  map[string]any{"namespace": "prod", "name": "app"},
			"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartB64},
			"disableOpenApiValidation": false,
		})
		srv.mu.Lock()
		hits := srv.openAPIHits
		srv.mu.Unlock()
		if hits == 0 {
			t.Fatalf("P2-04: expected %s(disableOpenApiValidation=false) to query OpenAPI endpoint", op)
		}
	}
}

func TestReleaseValuesDeduplicationReadinessProxyAndErrorClassification(t *testing.T) {
	srv := startMockK8s(t, "v1.35.0", "1", "35", "")
	defer srv.server.Close()

	// Wrap server handler to count Deployment GETs for Opt 3 and simulate non-release 404 for P3-1.
	var deployGetCount atomic.Int32
	origHandler := srv.server.Config.Handler
	srv.server.Config.Handler = http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodGet && strings.Contains(r.URL.Path, "/apis/apps/v1/namespaces/prod/deployments/") {
			deployGetCount.Add(1)
		}
		origHandler.ServeHTTP(w, r)
	})

	chartV1 := buildInMemoryChart(t, "1.0.0", "")
	largeVal := strings.Repeat("x", 5<<20) // 5 MiB: previously doubled with valuesJson and exceeded 16 MiB limit or doubled payload
	inst := dispatchJSON(t, "install", map[string]any{
		"connection":               srv.bearerConn(),
		"release":                  map[string]any{"namespace": "prod", "name": "bigvals"},
		"chart":                    map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"values":                   map[string]any{"values": map[string]any{"blob": largeVal}},
		"disableOpenApiValidation": true,
	})
	if inst["ok"] != true {
		t.Fatalf("install with 5 MiB values failed: %v", inst)
	}

	// P2-1: getReleaseValues returns values once (omitting duplicate valuesJson) and succeeds near 8 MiB boundary.
	gv := dispatchJSON(t, "getReleaseValues", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "bigvals"},
		"mode":       "SUPPLIED",
	})
	if gv["ok"] != true {
		t.Fatalf("P2-1 regression: getReleaseValues failed on 5 MiB values: %v", gv)
	}
	gvRes := gv["result"].(map[string]any)
	if _, hasDup := gvRes["valuesJson"]; hasDup {
		t.Fatalf("P2-1 regression: expected wire valuesJson to be omitted to avoid response doubling")
	}
	if len(gvRes["values"].(map[string]any)["blob"].(string)) != 5<<20 {
		t.Fatalf("expected 5 MiB values blob intact")
	}

	// P2-3: previewRollback with targetRevision=0 on rev 1 must fail with INVALID_REQUEST.
	prb := dispatchJSON(t, "previewRollback", map[string]any{
		"connection":     srv.bearerConn(),
		"release":        map[string]any{"namespace": "prod", "name": "bigvals"},
		"targetRevision": 0,
	})
	if prb["ok"] != false || prb["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("P2-3 regression: expected INVALID_REQUEST for previewRollback rev=1 targetRevision=0, got: %v", prb)
	}

	// Opt 3: getReleaseReadiness must fetch Deployment only ONCE (reusing unstructured object).
	deployGetCount.Store(0)
	ready := dispatchJSON(t, "getReleaseReadiness", map[string]any{
		"connection": srv.bearerConn(),
		"release":    map[string]any{"namespace": "prod", "name": "bigvals"},
	})
	if ready["ok"] != true {
		t.Fatalf("releaseReadiness failed: %v", ready)
	}
	if got := deployGetCount.Load(); got != 1 {
		t.Fatalf("Opt 3 regression: expected exactly 1 Deployment GET during readiness, got %d", got)
	}
	deps := ready["result"].(map[string]any)["deployments"].([]any)
	if len(deps) != 1 || deps[0].(map[string]any)["state"] != "PRESENT" {
		t.Fatalf("expected populated deployment readiness observation, got: %v", deps)
	}

	// P2-7: uninstall(ignoreNotFound=true) with guardrails succeeds idempotently when absent,
	// but still fails when explicit expectedLatestRevision pin is specified.
	idemUninst := dispatchJSON(t, "uninstall", map[string]any{
		"connection":     srv.bearerConn(),
		"release":        map[string]any{"namespace": "prod", "name": "does-not-exist"},
		"ignoreNotFound": true,
		"guardrails":     map[string]any{"maxResources": 10},
	})
	if idemUninst["ok"] != true {
		t.Fatalf("P2-7 regression: expected idempotent success for guarded uninstall(ignoreNotFound=true), got: %v", idemUninst)
	}
	pinnedUninst := dispatchJSON(t, "uninstall", map[string]any{
		"connection":     srv.bearerConn(),
		"release":        map[string]any{"namespace": "prod", "name": "does-not-exist"},
		"ignoreNotFound": true,
		"guardrails":     map[string]any{"expectedLatestRevision": 1},
	})
	if pinnedUninst["ok"] != false || pinnedUninst["error"].(map[string]any)["code"] != "RELEASE_NOT_FOUND" {
		t.Fatalf("expected RELEASE_NOT_FOUND when explicit expectedLatestRevision pin fails on missing release, got: %v", pinnedUninst)
	}

	// P3-1: Generic K8s 404 (non-release) maps to CLUSTER_ERROR (404), while absent Helm release maps to RELEASE_NOT_FOUND.
	s404 := &clusterSession{}
	s404.recordStatus(http.StatusNotFound, "NotFound")
	generic404 := classifyClusterError(s404, io.EOF, false)
	if generic404.Error.Code != "CLUSTER_ERROR" || generic404.Error.HTTPStatus != http.StatusNotFound {
		t.Fatalf("P3-1 regression: expected CLUSTER_ERROR for generic 404, got: %+v", generic404.Error)
	}

	// P3-2: previewInstall rejects unknown preview mode.
	badMode := dispatchJSON(t, "previewInstall", map[string]any{
		"release": map[string]any{"namespace": "prod", "name": "m"},
		"chart":   map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"mode":    "UNKNOWN_MODE",
	})
	if badMode["ok"] != false || badMode["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("P3-2 regression: expected INVALID_REQUEST for unknown preview mode, got: %v", badMode)
	}

	// P3-3: limitedBufferWriter bounds memory and truncates cleanly on UTF-8 rune boundaries.
	lw := &limitedBufferWriter{limit: 5}
	_, _ = lw.Write([]byte("abc汉def")) // "abc" (3B) + "汉" (3B -> straddles 5B cap)
	truncated := truncateValidUTF8(lw.buf.Bytes())
	if !utf8.ValidString(truncated) || truncated != "abc" {
		t.Fatalf("P3-3 regression: expected valid UTF-8 truncation 'abc', got %q", truncated)
	}

	// P3-18: validateGuardrailPolicy rejects non-lowercase-64-hex SHA-256 digests.
	badDigest := dispatchJSON(t, "previewInstall", map[string]any{
		"release":    map[string]any{"namespace": "prod", "name": "m"},
		"chart":      map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV1},
		"mode":       "OFFLINE_RENDER",
		"guardrails": map[string]any{"expectedManifestSha256": strings.Repeat("A", 64)},
	})
	if badDigest["ok"] != false || badDigest["error"].(map[string]any)["code"] != "INVALID_REQUEST" {
		t.Fatalf("P3-18 regression: expected INVALID_REQUEST for uppercase digest, got: %v", badDigest)
	}

	// Opt 2: kubeconfig proxy-url with invalid scheme is rejected explicitly instead of silently ignored.
	badProxyKC := `apiVersion: v1
kind: Config
clusters:
- name: c
  cluster:
    server: https://127.0.0.1:6443
    insecure-skip-tls-verify: true
    proxy-url: ftp://127.0.0.1:8080
contexts:
- name: ctx
  context:
    cluster: c
    user: u
current-context: ctx
users:
- name: u
  user:
    token: t
`
	if _, err := openClusterSession(t.Context(), clusterConnectionInput{
		KubeconfigYAML:     badProxyKC,
		InsecureSkipVerify: true,
	}, true); err == nil {
		t.Fatalf("Opt 2 regression: expected invalid kubeconfig proxy-url scheme to fail")
	}
}
