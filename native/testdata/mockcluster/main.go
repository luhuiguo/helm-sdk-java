// SPDX-License-Identifier: Apache-2.0

// mockcluster is a disposable stateful HTTPS Kubernetes API loopback fixture
// for C ABI and Java packaged-JAR smoke tests. Not for deployment.
package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"flag"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	jsonpatch "github.com/evanphx/json-patch/v5"
	metav1 "k8s.io/apimachinery/pkg/apis/meta/v1"
	"k8s.io/apimachinery/pkg/version"
	syaml "sigs.k8s.io/yaml"
)

type store struct {
	mu                  sync.Mutex
	token               string
	gitVersion          string
	major               string
	minor               string
	warningText         string
	objects             map[string]map[string]any
	rvSeq               int64
	uidSeq              int64
	deployRev           map[string]int
	writeRequests       int64
	dryRunWriteRequests int64
}

func (s *store) nextRV() string {
	s.rvSeq++
	return strconv.FormatInt(s.rvSeq, 10)
}

func (s *store) nextUID() string {
	s.uidSeq++
	return fmt.Sprintf("11111111-2222-4333-8444-%012d", s.uidSeq)
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

func cloneMap(src map[string]any) map[string]any {
	raw, _ := json.Marshal(src)
	var dst map[string]any
	_ = json.Unmarshal(raw, &dst)
	return dst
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

func (s *store) serve(w http.ResponseWriter, r *http.Request) {
	if r.Header.Get("Authorization") != "Bearer "+s.token {
		writeJSON(w, http.StatusUnauthorized, metav1.Status{
			TypeMeta: metav1.TypeMeta{APIVersion: "v1", Kind: "Status"},
			Status:   metav1.StatusFailure,
			Reason:   metav1.StatusReasonUnauthorized,
			Code:     401,
		})
		return
	}
	if s.warningText != "" {
		w.Header().Add("Warning", fmt.Sprintf("299 - %q", s.warningText))
	}
	if r.URL.Path == "/_test/stats" && r.Method == http.MethodGet {
		s.mu.Lock()
		stats := map[string]int64{
			"writeRequests":       s.writeRequests,
			"dryRunWriteRequests": s.dryRunWriteRequests,
		}
		s.mu.Unlock()
		writeJSON(w, 200, stats)
		return
	}
	switch r.Method {
	case http.MethodPost, http.MethodPut, http.MethodPatch, http.MethodDelete:
		s.mu.Lock()
		if r.URL.Query().Get("dryRun") == "All" {
			s.dryRunWriteRequests++
		} else {
			s.writeRequests++
		}
		s.mu.Unlock()
	}
	switch r.URL.Path {
	case "/version":
		writeJSON(w, 200, version.Info{Major: s.major, Minor: s.minor, GitVersion: s.gitVersion})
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

	parts := strings.Split(strings.Trim(r.URL.Path, "/"), "/")
	if len(parts) == 4 && parts[0] == "api" && parts[1] == "v1" && parts[2] == "namespaces" {
		writeJSON(w, 200, map[string]any{
			"apiVersion": "v1", "kind": "Namespace",
			"metadata": map[string]any{"name": parts[3], "uid": "ns-uid-" + parts[3], "resourceVersion": "1"},
		})
		return
	}
	var apiVersion, ns, res, name string
	if len(parts) >= 5 && parts[0] == "api" && parts[2] == "namespaces" {
		apiVersion, ns, res = parts[1], parts[3], parts[4]
		if len(parts) >= 6 {
			name = parts[5]
		}
	} else if len(parts) >= 6 && parts[0] == "apis" && parts[3] == "namespaces" {
		apiVersion, ns, res = parts[1]+"/"+parts[2], parts[4], parts[5]
		if len(parts) >= 7 {
			name = parts[6]
		}
	} else {
		http.NotFound(w, r)
		return
	}

	kindByRes := map[string]string{"secrets": "Secret", "configmaps": "ConfigMap", "services": "Service", "deployments": "Deployment", "ingresses": "Ingress"}
	kind := kindByRes[res]
	prefix := apiVersion + "/" + res + "/" + ns + "/"
	dryRun := r.URL.Query().Get("dryRun") == "All"

	s.mu.Lock()
	defer s.mu.Unlock()
	switch r.Method {
	case http.MethodGet:
		if name == "" {
			items := []map[string]any{}
			for k, obj := range s.objects {
				if strings.HasPrefix(k, prefix) && matchesSelector(obj, r.URL.Query().Get("labelSelector")) {
					items = append(items, cloneMap(obj))
				}
			}
			writeJSON(w, 200, map[string]any{"apiVersion": apiVersion, "kind": kind + "List", "metadata": map[string]any{"resourceVersion": s.nextRV()}, "items": items})
			return
		}
		obj, ok := s.objects[prefix+name]
		if !ok {
			writeJSON(w, 404, metav1.Status{TypeMeta: metav1.TypeMeta{APIVersion: "v1", Kind: "Status"}, Status: metav1.StatusFailure, Reason: metav1.StatusReasonNotFound, Code: 404})
			return
		}
		writeJSON(w, 200, cloneMap(obj))
	case http.MethodPost:
		raw, _ := io.ReadAll(r.Body)
		var obj map[string]any
		if json.Unmarshal(raw, &obj) != nil {
			w.WriteHeader(400)
			return
		}
		metaMap := obj["metadata"].(map[string]any)
		k := prefix + metaMap["name"].(string)
		if _, exists := s.objects[k]; exists {
			writeJSON(w, 409, metav1.Status{Status: metav1.StatusFailure, Reason: metav1.StatusReasonAlreadyExists, Code: 409})
			return
		}
		obj["apiVersion"], obj["kind"] = apiVersion, kind
		metaMap["namespace"], metaMap["uid"], metaMap["resourceVersion"], metaMap["generation"] = ns, s.nextUID(), s.nextRV(), int64(1)
		s.controllerTick(kind, k, obj)
		if !dryRun {
			s.objects[k] = cloneMap(obj)
		}
		writeJSON(w, 201, obj)
	case http.MethodPut:
		raw, _ := io.ReadAll(r.Body)
		var obj map[string]any
		if json.Unmarshal(raw, &obj) != nil {
			w.WriteHeader(400)
			return
		}
		k := prefix + name
		prev, ok := s.objects[k]
		if !ok {
			writeJSON(w, 404, metav1.Status{Status: metav1.StatusFailure, Reason: metav1.StatusReasonNotFound, Code: 404})
			return
		}
		metaMap := obj["metadata"].(map[string]any)
		prevMeta := prev["metadata"].(map[string]any)
		metaMap["uid"], metaMap["namespace"], metaMap["resourceVersion"] = prevMeta["uid"], ns, s.nextRV()
		metaMap["generation"] = int64(prevMeta["generation"].(float64)) + 1
		s.controllerTick(kind, k, obj)
		if !dryRun {
			s.objects[k] = cloneMap(obj)
		}
		writeJSON(w, 200, obj)
	case http.MethodPatch:
		raw, _ := io.ReadAll(r.Body)
		if converted, err := syaml.YAMLToJSON(raw); err == nil {
			raw = converted
		}
		k := prefix + name
		prev, ok := s.objects[k]
		if !ok {
			if strings.Contains(r.Header.Get("Content-Type"), "apply-patch") {
				var obj map[string]any
				_ = json.Unmarshal(raw, &obj)
				metaMap := obj["metadata"].(map[string]any)
				obj["apiVersion"], obj["kind"] = apiVersion, kind
				metaMap["namespace"], metaMap["uid"], metaMap["resourceVersion"], metaMap["generation"] = ns, s.nextUID(), s.nextRV(), int64(1)
				s.controllerTick(kind, k, obj)
				if !dryRun {
					s.objects[k] = cloneMap(obj)
				}
				writeJSON(w, 200, obj)
				return
			}
			writeJSON(w, 404, metav1.Status{Status: metav1.StatusFailure, Reason: metav1.StatusReasonNotFound, Code: 404})
			return
		}
		prevRaw, _ := json.Marshal(prev)
		mergedRaw, err := jsonpatch.MergePatch(prevRaw, raw)
		if err != nil {
			w.WriteHeader(400)
			return
		}
		var merged map[string]any
		_ = json.Unmarshal(mergedRaw, &merged)
		metaMap := merged["metadata"].(map[string]any)
		metaMap["resourceVersion"] = s.nextRV()
		if !dryRun {
			metaMap["generation"] = int64(prev["metadata"].(map[string]any)["generation"].(float64)) + 1
			s.controllerTick(kind, k, merged)
			s.objects[k] = cloneMap(merged)
		}
		writeJSON(w, 200, merged)
	case http.MethodDelete:
		k := prefix + name
		obj, ok := s.objects[k]
		if !ok {
			writeJSON(w, 404, metav1.Status{Status: metav1.StatusFailure, Reason: metav1.StatusReasonNotFound, Code: 404})
			return
		}
		if !dryRun {
			delete(s.objects, k)
		}
		writeJSON(w, 200, obj)
	}
}

func (s *store) controllerTick(kind, key string, obj map[string]any) {
	if kind != "Deployment" {
		return
	}
	s.deployRev[key]++
	metaMap := obj["metadata"].(map[string]any)
	ann, ok := metaMap["annotations"].(map[string]any)
	if !ok || ann == nil {
		ann = map[string]any{}
		metaMap["annotations"] = ann
	}
	ann["deployment.kubernetes.io/revision"] = strconv.Itoa(s.deployRev[key])
	gen := int64(1)
	if g, ok := metaMap["generation"].(int64); ok {
		gen = g
	} else if gf, ok := metaMap["generation"].(float64); ok {
		gen = int64(gf)
	}
	obj["status"] = map[string]any{
		"observedGeneration": gen, "replicas": 1, "updatedReplicas": 1, "readyReplicas": 1, "availableReplicas": 1,
		"conditions": []any{map[string]any{"type": "Available", "status": "True", "reason": "MinimumReplicasAvailable"}},
	}
}

func main() {
	gitVersion := flag.String("version", "v1.35.0-eks-smoke1", "Kubernetes gitVersion to report")
	major := flag.String("major", "1", "Kubernetes major version")
	minor := flag.String("minor", "35", "Kubernetes minor version")
	warningText := flag.String("warning", "", "Optional Kubernetes API Warning text to emit")
	flag.Parse()

	caKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	caTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "mockcluster-ca"},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(24 * time.Hour),
		KeyUsage: x509.KeyUsageCertSign | x509.KeyUsageCRLSign, BasicConstraintsValid: true, IsCA: true,
	}
	caDER, _ := x509.CreateCertificate(rand.Reader, caTmpl, caTmpl, &caKey.PublicKey, caKey)
	caCert, _ := x509.ParseCertificate(caDER)
	caPEM := string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: caDER}))

	srvKey, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	srvTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(2), Subject: pkix.Name{CommonName: "127.0.0.1"},
		IPAddresses: []net.IP{net.ParseIP("127.0.0.1")}, DNSNames: []string{"localhost"},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(24 * time.Hour),
		KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	srvDER, _ := x509.CreateCertificate(rand.Reader, srvTmpl, caCert, &srvKey.PublicKey, caKey)
	srvKeyDER, _ := x509.MarshalECPrivateKey(srvKey)
	tlsCert, _ := tls.X509KeyPair(
		pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: srvDER}),
		pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: srvKeyDER}),
	)

	st := &store{
		token:       "synthetic-smoke-token",
		gitVersion:  *gitVersion,
		major:       *major,
		minor:       *minor,
		warningText: *warningText,
		objects:     map[string]map[string]any{},
		deployRev:   map[string]int{},
	}
	srv := httptest.NewUnstartedServer(http.HandlerFunc(st.serve))
	srv.TLS = &tls.Config{Certificates: []tls.Certificate{tlsCert}}
	srv.StartTLS()
	defer srv.Close()

	kc := fmt.Sprintf("apiVersion: v1\nkind: Config\ncurrent-context: smoke\nclusters:\n- name: c\n  cluster:\n    server: %s\n    certificate-authority-data: %s\ncontexts:\n- name: smoke\n  context:\n    cluster: c\n    user: u\nusers:\n- name: u\n  user:\n    token: %s\n",
		srv.URL, base64.StdEncoding.EncodeToString([]byte(caPEM)), st.token)

	_ = json.NewEncoder(os.Stdout).Encode(map[string]string{
		"serverUrl":        srv.URL,
		"caCertificatePem": caPEM,
		"bearerToken":      st.token,
		"kubeconfigYaml":   kc,
		"namespace":        "sandbox",
	})
	done := make(chan struct{})
	go func() { _, _ = io.Copy(io.Discard, os.Stdin); close(done) }()
	select {
	case <-done:
	case <-time.After(2 * time.Minute):
	}
}
