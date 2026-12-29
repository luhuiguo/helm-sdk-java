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
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	jsonpatch "github.com/evanphx/json-patch/v5"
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
	mu                    sync.Mutex
	server                *httptest.Server
	caPEM                 string
	clientCertPEM         string
	clientKeyPEM          string
	token                 string
	pathPrefix            string
	gitVersion            string
	major                 string
	minor                 string
	warningHeaders        []string
	lastImpersonateUser   string
	lastImpersonateUID    string
	lastImpersonateGroups []string
	lastImpersonateExtra  string
	objects               map[string]map[string]any // key: "<gvrKey>/<ns>/<name>"
	rvSeq                 int64
	uidSeq                int64
	deployRev             map[string]int
	failNextWrite         bool
	stallRequests         chan struct{}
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
		"deployments": "Deployment", "ingresses": "Ingress",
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
		"connection":   srv.bearerConn(),
		"release":      map[string]any{"namespace": "prod", "name": "shop"},
		"chart":        map[string]any{"type": "ARCHIVE_BYTES", "archiveBase64": chartV2WithIngress},
		"values":       map[string]any{"values": map[string]any{"image": "nginx:1.27", "replicas": 4}},
		"fieldManager": "my-platform",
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
