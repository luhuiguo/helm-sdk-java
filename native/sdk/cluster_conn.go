// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/Masterminds/semver/v3"
	"helm.sh/helm/v4/pkg/action"
	"helm.sh/helm/v4/pkg/release"
	"helm.sh/helm/v4/pkg/storage"
	"helm.sh/helm/v4/pkg/storage/driver"
	apierrors "k8s.io/apimachinery/pkg/api/errors"
	"k8s.io/apimachinery/pkg/api/meta"
	metav1 "k8s.io/apimachinery/pkg/apis/meta/v1"
	utilnet "k8s.io/apimachinery/pkg/util/net"
	"k8s.io/apimachinery/pkg/version"
	"k8s.io/cli-runtime/pkg/genericclioptions"
	"k8s.io/client-go/discovery"
	"k8s.io/client-go/discovery/cached/memory"
	"k8s.io/client-go/dynamic"
	"k8s.io/client-go/kubernetes"
	"k8s.io/client-go/rest"
	"k8s.io/client-go/restmapper"
	"k8s.io/client-go/tools/clientcmd"
	clientcmdapi "k8s.io/client-go/tools/clientcmd/api"
)

const (
	defaultClusterTimeoutMs = 60_000
	maxClusterTimeoutMs     = 600_000
	maxK8sResponseBytes     = 32 << 20
	maxKubeconfigBytes      = 2 << 20
	maxServerWarnings       = 32
	maxServerWarningLength  = 512
	maxSQLConnStringBytes   = 4096
	maxSQLDriverCacheSize   = 16
)

var (
	errClusterConfig      = errors.New("invalid cluster connection configuration")
	errClusterExecBlocked = errors.New("kubeconfig exec credential plugins are disabled for safety")
	errClusterReadOnly    = errors.New("non-dry-run write blocked in read-only session")
	errSQLStorageError    = errors.New("sql storage driver initialization failed")
	errSQLDriverCacheFull = errors.New("sql storage driver cache capacity reached")
	bearerTokenPattern    = regexp.MustCompile(`^[A-Za-z0-9._~+/-]+=*$`)
	sqlDriverCacheMu      sync.Mutex
	sqlDriverCache        = map[string]*driver.SQL{}
	sqlDriverPending      = map[string]*sqlDriverCall{}
)

type sqlDriverCall struct {
	done chan struct{}
	drv  *driver.SQL
	err  error
}

type impersonationInput struct {
	UserName string              `json:"userName"`
	UID      string              `json:"uid,omitempty"`
	Groups   []string            `json:"groups,omitempty"`
	Extra    map[string][]string `json:"extra,omitempty"`
}

// clusterConnectionInput supports explicit HTTPS endpoints (Bearer, mTLS, Basic)
// as well as explicitly passed kubeconfig bytes/paths (never ambient ~/.kube/config),
// optional Kubernetes user impersonation, and SECRET / CONFIGMAP / SQL release storage.
type clusterConnectionInput struct {
	ServerURL           string              `json:"serverUrl,omitempty"`
	CACertificatePEM    string              `json:"caCertificatePem,omitempty"`
	UseSystemTrustStore bool                `json:"useSystemTrustStore,omitempty"`
	InsecureSkipVerify  bool                `json:"insecureSkipVerify,omitempty"`
	AuthType            string              `json:"authType,omitempty"` // BEARER_TOKEN | CLIENT_CERTIFICATE | BASIC_AUTH | KUBECONFIG
	BearerToken         string              `json:"bearerToken,omitempty"`
	ClientCertPEM       string              `json:"clientCertificatePem,omitempty"`
	ClientKeyPEM        string              `json:"clientKeyPem,omitempty"`
	Username            string              `json:"username,omitempty"`
	Password            string              `json:"password,omitempty"`
	KubeconfigYAML      string              `json:"kubeconfigYaml,omitempty"`
	KubeconfigPath      string              `json:"kubeconfigPath,omitempty"`
	KubeContext         string              `json:"kubeContext,omitempty"`
	ProxyURL            string              `json:"proxyUrl,omitempty"`
	TimeoutMillis       int                 `json:"timeoutMillis,omitempty"`
	QPS                 int                 `json:"qps,omitempty"`
	Burst               int                 `json:"burst,omitempty"`
	StorageDriver       string              `json:"storageDriver,omitempty"` // SECRET (default) | CONFIGMAP | SQL
	SQLConnectionString string              `json:"sqlConnectionString,omitempty"`
	Impersonate         *impersonationInput `json:"impersonate,omitempty"`
}

type clusterVersionDTO struct {
	Compatibility        string   `json:"compatibility"`
	ServerVersion        string   `json:"serverVersion,omitempty"`
	Major                string   `json:"major,omitempty"`
	Minor                string   `json:"minor,omitempty"`
	CompatibilityWarning string   `json:"compatibilityWarning,omitempty"`
	ServerWarnings       []string `json:"serverWarnings,omitempty"`
}

type clusterSession struct {
	ctx                 context.Context
	cancel              context.CancelFunc
	timeout             time.Duration
	storageDriver       string
	sqlConnectionString string
	readOnly            bool
	ssaFieldManager     string
	restConfig          *rest.Config
	transport           *http.Transport
	mutationAttempted   atomic.Bool
	mu                  sync.Mutex
	lastHTTPStatus      int
	lastK8sReason       string
	lastServerVersion   clusterVersionDTO
	probed              bool
	serverWarnings      []string
	serverWarningSeen   map[string]struct{}
}

func parseExplicitCertPool(raw string) (*x509.CertPool, error) {
	pool := x509.NewCertPool()
	data := bytes.TrimSpace([]byte(raw))
	count := 0
	for len(data) > 0 {
		if !bytes.HasPrefix(data, []byte("-----BEGIN CERTIFICATE-----")) {
			return nil, errClusterConfig
		}
		block, restBytes := pem.Decode(data)
		if block == nil || block.Type != "CERTIFICATE" || len(block.Headers) != 0 {
			return nil, errClusterConfig
		}
		if bytes.Count(data[:len(data)-len(restBytes)], []byte("-----BEGIN ")) != 1 {
			return nil, errClusterConfig
		}
		cert, err := x509.ParseCertificate(block.Bytes)
		if err != nil {
			return nil, errClusterConfig
		}
		pool.AddCert(cert)
		count++
		data = bytes.TrimSpace(restBytes)
	}
	if count == 0 {
		return nil, errClusterConfig
	}
	return pool, nil
}

func validateClusterURL(raw string) (*url.URL, error) {
	if raw == "" || len(raw) > 2048 {
		return nil, errClusterConfig
	}
	for _, r := range raw {
		if r <= 32 || r >= 127 || r == '\\' {
			return nil, errClusterConfig
		}
	}
	u, err := url.Parse(raw)
	if err != nil || u.Scheme != "https" || u.Host == "" || u.Hostname() == "" ||
		u.User != nil || u.Opaque != "" || u.RawQuery != "" || u.Fragment != "" {
		return nil, errClusterConfig
	}
	if port := u.Port(); port != "" {
		p, err := strconv.Atoi(port)
		if err != nil || p < 1 || p > 65535 {
			return nil, errClusterConfig
		}
	}
	return u, nil
}

func openClusterSession(parent context.Context, conn clusterConnectionInput, readOnly bool) (*clusterSession, error) {
	timeoutMs := conn.TimeoutMillis
	if timeoutMs == 0 {
		timeoutMs = defaultClusterTimeoutMs
	}
	if timeoutMs < 1 || timeoutMs > maxClusterTimeoutMs {
		return nil, errClusterConfig
	}
	timeout := time.Duration(timeoutMs) * time.Millisecond

	driverName := "secret"
	switch strings.ToUpper(conn.StorageDriver) {
	case "", "SECRET":
		driverName = "secret"
		if conn.SQLConnectionString != "" {
			return nil, errClusterConfig
		}
	case "CONFIGMAP":
		driverName = "configmap"
		if conn.SQLConnectionString != "" {
			return nil, errClusterConfig
		}
	case "SQL":
		driverName = "sql"
		if !validSQLConnectionString(conn.SQLConnectionString) {
			return nil, errClusterConfig
		}
	default:
		return nil, errClusterConfig
	}

	var impersonateCfg rest.ImpersonationConfig
	if conn.Impersonate != nil {
		ic, err := validateImpersonation(conn.Impersonate)
		if err != nil {
			return nil, errClusterConfig
		}
		impersonateCfg = ic
	}

	var restCfg *rest.Config
	var err error
	authType := strings.ToUpper(conn.AuthType)
	if authType == "" {
		switch {
		case conn.KubeconfigYAML != "" || conn.KubeconfigPath != "":
			authType = "KUBECONFIG"
		case conn.ClientCertPEM != "" || conn.ClientKeyPEM != "":
			authType = "CLIENT_CERTIFICATE"
		case conn.Username != "":
			authType = "BASIC_AUTH"
		default:
			authType = "BEARER_TOKEN"
		}
	}

	switch authType {
	case "KUBECONFIG":
		var rawKC []byte
		if conn.KubeconfigYAML != "" && conn.KubeconfigPath != "" {
			return nil, errClusterConfig
		}
		if conn.KubeconfigYAML != "" {
			if len(conn.KubeconfigYAML) > maxKubeconfigBytes {
				return nil, errClusterConfig
			}
			rawKC = []byte(conn.KubeconfigYAML)
		} else if conn.KubeconfigPath != "" {
			rawKC, err = readLocalFileBounded(conn.KubeconfigPath, maxKubeconfigBytes)
			if err != nil {
				return nil, errClusterConfig
			}
		} else {
			return nil, errClusterConfig
		}
		apiCfg, err := clientcmd.Load(rawKC)
		if err != nil {
			return nil, errClusterConfig
		}
		overrides := &clientcmd.ConfigOverrides{}
		if conn.KubeContext != "" {
			overrides.CurrentContext = conn.KubeContext
		}
		clientCfg := clientcmd.NewNonInteractiveClientConfig(*apiCfg, conn.KubeContext, overrides, nil)
		restCfg, err = clientCfg.ClientConfig()
		if err != nil {
			return nil, errClusterConfig
		}
		if restCfg.ExecProvider != nil || restCfg.AuthProvider != nil {
			return nil, errClusterExecBlocked
		}
		if conn.ServerURL != "" {
			u, err := validateClusterURL(conn.ServerURL)
			if err != nil {
				return nil, err
			}
			restCfg.Host = u.String()
		}
	case "BEARER_TOKEN", "CLIENT_CERTIFICATE", "BASIC_AUTH":
		u, err := validateClusterURL(conn.ServerURL)
		if err != nil {
			return nil, err
		}
		restCfg = &rest.Config{Host: u.String()}
		switch authType {
		case "BEARER_TOKEN":
			if conn.BearerToken == "" || len(conn.BearerToken) > 32*1024 || !bearerTokenPattern.MatchString(conn.BearerToken) {
				return nil, errClusterConfig
			}
			restCfg.BearerToken = conn.BearerToken
		case "CLIENT_CERTIFICATE":
			if conn.ClientCertPEM == "" || conn.ClientKeyPEM == "" {
				return nil, errClusterConfig
			}
			if _, err := tls.X509KeyPair([]byte(conn.ClientCertPEM), []byte(conn.ClientKeyPEM)); err != nil {
				return nil, errClusterConfig
			}
			restCfg.TLSClientConfig.CertData = []byte(conn.ClientCertPEM)
			restCfg.TLSClientConfig.KeyData = []byte(conn.ClientKeyPEM)
		case "BASIC_AUTH":
			if conn.Username == "" || conn.Password == "" {
				return nil, errClusterConfig
			}
			restCfg.Username = conn.Username
			restCfg.Password = conn.Password
		}
	default:
		return nil, errClusterConfig
	}

	if conn.CACertificatePEM != "" {
		if _, err := parseExplicitCertPool(conn.CACertificatePEM); err != nil {
			return nil, err
		}
		restCfg.TLSClientConfig.CAData = []byte(conn.CACertificatePEM)
		restCfg.TLSClientConfig.CAFile = ""
	}
	if conn.InsecureSkipVerify {
		restCfg.TLSClientConfig.Insecure = true
		restCfg.TLSClientConfig.CAData = nil
		restCfg.TLSClientConfig.CAFile = ""
	} else if !conn.UseSystemTrustStore && len(restCfg.TLSClientConfig.CAData) == 0 && restCfg.TLSClientConfig.CAFile == "" {
		// Require explicit CA, explicit system trust store opt-in, or kubeconfig CA.
		return nil, errClusterConfig
	}

	var proxyFunc func(*http.Request) (*url.URL, error)
	if conn.ProxyURL != "" {
		pu, err := url.Parse(conn.ProxyURL)
		if err != nil || (pu.Scheme != "http" && pu.Scheme != "https") || pu.Host == "" {
			return nil, errClusterConfig
		}
		proxyFunc = http.ProxyURL(pu)
	} else if restCfg.Proxy != nil {
		// Honor explicit proxy-url from kubeconfig after validating its scheme and host.
		probeReq := &http.Request{URL: &url.URL{Scheme: "https", Host: "kubernetes.default.svc"}}
		pu, perr := restCfg.Proxy(probeReq)
		if perr != nil {
			return nil, errClusterConfig
		}
		if pu != nil {
			if (pu.Scheme != "http" && pu.Scheme != "https") || pu.Host == "" {
				return nil, errClusterConfig
			}
			proxyFunc = http.ProxyURL(pu)
		}
	}

	tlsCfg, err := buildClusterTLSConfig(restCfg, conn.UseSystemTrustStore)
	if err != nil {
		return nil, errClusterConfig
	}

	// Enable Keep-Alive and HTTP/2 within the session so multi-object reads/updates
	// avoid redundant TCP + TLS handshakes.
	transport := &http.Transport{
		Proxy:                  proxyFunc,
		DialContext:            (&net.Dialer{Timeout: min(timeout, 30*time.Second), KeepAlive: 30 * time.Second}).DialContext,
		ForceAttemptHTTP2:      true,
		TLSClientConfig:        tlsCfg,
		TLSHandshakeTimeout:    min(timeout, 15*time.Second),
		ResponseHeaderTimeout:  timeout,
		MaxIdleConns:           16,
		MaxIdleConnsPerHost:    16,
		IdleConnTimeout:        30 * time.Second,
		MaxResponseHeaderBytes: 64 << 10,
	}

	ctx, cancel := context.WithTimeout(parent, timeout)
	session := &clusterSession{
		ctx:                 ctx,
		cancel:              cancel,
		timeout:             timeout,
		storageDriver:       driverName,
		sqlConnectionString: conn.SQLConnectionString,
		readOnly:            readOnly,
		transport:           transport,
	}

	qps := float32(50)
	if conn.QPS > 0 && conn.QPS <= 1000 {
		qps = float32(conn.QPS)
	}
	burst := 100
	if conn.Burst > 0 && conn.Burst <= 2000 {
		burst = conn.Burst
	}

	// Build final rest.Config with our explicit transport + guarded RoundTripper.
	finalCfg := rest.CopyConfig(restCfg)
	finalCfg.TLSClientConfig = rest.TLSClientConfig{} // owned by our explicit transport
	finalCfg.Transport = &auditedClusterRoundTripper{base: transport, session: session}
	finalCfg.ContentConfig = rest.ContentConfig{ContentType: "application/json", AcceptContentTypes: "application/json"}
	finalCfg.Timeout = timeout
	finalCfg.QPS = qps
	finalCfg.Burst = burst
	finalCfg.UserAgent = "helm-sdk-java"
	finalCfg.WarningHandler = rest.NoWarnings{}
	finalCfg.WarningHandlerWithContext = rest.NoWarnings{}
	if impersonateCfg.UserName != "" {
		finalCfg.Impersonate = impersonateCfg
	}
	session.restConfig = finalCfg
	return session, nil
}

func validSQLConnectionString(raw string) bool {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" || len(trimmed) > maxSQLConnStringBytes {
		return false
	}
	for _, r := range trimmed {
		if r < 0x20 || r == 0x7f {
			return false
		}
	}
	lower := strings.ToLower(trimmed)
	return strings.HasPrefix(lower, "postgres://") ||
		strings.HasPrefix(lower, "postgresql://") ||
		(strings.Contains(lower, "host=") && strings.Contains(lower, "dbname="))
}

func validHeaderValue(s string, maxLen int) bool {
	if len(s) == 0 || len(s) > maxLen {
		return false
	}
	for _, r := range s {
		if r < 0x20 || r == 0x7f {
			return false
		}
	}
	return true
}

func validateImpersonation(in *impersonationInput) (rest.ImpersonationConfig, error) {
	if in == nil || !validHeaderValue(in.UserName, 256) {
		return rest.ImpersonationConfig{}, errClusterConfig
	}
	if in.UID != "" && !validHeaderValue(in.UID, 256) {
		return rest.ImpersonationConfig{}, errClusterConfig
	}
	if len(in.Groups) > 64 || len(in.Extra) > 32 {
		return rest.ImpersonationConfig{}, errClusterConfig
	}
	groups := make([]string, 0, len(in.Groups))
	for _, g := range in.Groups {
		if !validHeaderValue(g, 256) {
			return rest.ImpersonationConfig{}, errClusterConfig
		}
		groups = append(groups, g)
	}
	var extra map[string][]string
	if len(in.Extra) > 0 {
		extra = make(map[string][]string, len(in.Extra))
		for k, vals := range in.Extra {
			if !validHeaderValue(k, 128) || len(vals) == 0 || len(vals) > 16 {
				return rest.ImpersonationConfig{}, errClusterConfig
			}
			cp := make([]string, 0, len(vals))
			for _, v := range vals {
				if !validHeaderValue(v, 256) {
					return rest.ImpersonationConfig{}, errClusterConfig
				}
				cp = append(cp, v)
			}
			extra[k] = cp
		}
	}
	return rest.ImpersonationConfig{
		UserName: in.UserName,
		UID:      in.UID,
		Groups:   groups,
		Extra:    extra,
	}, nil
}

func buildClusterTLSConfig(cfg *rest.Config, useSystemRoots bool) (*tls.Config, error) {
	tlsCfg := &tls.Config{
		MinVersion:         tls.VersionTLS12,
		InsecureSkipVerify: cfg.TLSClientConfig.Insecure, //nolint:gosec // explicit opt-in by caller
		ServerName:         cfg.TLSClientConfig.ServerName,
	}
	if !cfg.TLSClientConfig.Insecure {
		if len(cfg.TLSClientConfig.CAData) > 0 {
			pool, err := parseExplicitCertPool(string(cfg.TLSClientConfig.CAData))
			if err != nil {
				return nil, err
			}
			tlsCfg.RootCAs = pool
		} else if cfg.TLSClientConfig.CAFile != "" {
			raw, err := readLocalFileBounded(cfg.TLSClientConfig.CAFile, 2<<20)
			if err != nil {
				return nil, err
			}
			pool, err := parseExplicitCertPool(string(raw))
			if err != nil {
				return nil, err
			}
			tlsCfg.RootCAs = pool
		} else if !useSystemRoots {
			return nil, errClusterConfig
		}
	}
	if len(cfg.TLSClientConfig.CertData) > 0 && len(cfg.TLSClientConfig.KeyData) > 0 {
		cert, err := tls.X509KeyPair(cfg.TLSClientConfig.CertData, cfg.TLSClientConfig.KeyData)
		if err != nil {
			return nil, err
		}
		tlsCfg.Certificates = []tls.Certificate{cert}
	} else if cfg.TLSClientConfig.CertFile != "" && cfg.TLSClientConfig.KeyFile != "" {
		certData, err := readLocalFileBounded(cfg.TLSClientConfig.CertFile, 1<<20)
		if err != nil {
			return nil, err
		}
		keyData, err := readLocalFileBounded(cfg.TLSClientConfig.KeyFile, 1<<20)
		if err != nil {
			return nil, err
		}
		cert, err := tls.X509KeyPair(certData, keyData)
		if err != nil {
			return nil, err
		}
		tlsCfg.Certificates = []tls.Certificate{cert}
	}
	return tlsCfg, nil
}

func (s *clusterSession) close() {
	s.cancel()
	s.transport.CloseIdleConnections()
}

func (s *clusterSession) recordStatus(code int, reason string) {
	s.mu.Lock()
	s.lastHTTPStatus = code
	if reason != "" {
		s.lastK8sReason = reason
	}
	s.mu.Unlock()
}

func (s *clusterSession) diagnosticStatus() (int, string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.lastHTTPStatus, s.lastK8sReason
}

func sanitizeServerWarning(raw string) string {
	var b strings.Builder
	b.Grow(min(len(raw), maxServerWarningLength))
	runes := 0
	for _, r := range raw {
		if r == '\r' || r == '\n' || r == '\t' {
			r = ' '
		} else if r < 0x20 || r == 0x7f {
			continue
		}
		if runes >= maxServerWarningLength {
			break
		}
		b.WriteRune(r)
		runes++
	}
	return strings.TrimSpace(b.String())
}

func (s *clusterSession) recordServerWarnings(headers []string) {
	if len(headers) == 0 {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if len(s.serverWarnings) >= maxServerWarnings {
		return
	}
	if s.serverWarningSeen == nil {
		s.serverWarningSeen = map[string]struct{}{}
	}
	add := func(raw string) {
		if len(s.serverWarnings) >= maxServerWarnings {
			return
		}
		msg := sanitizeServerWarning(raw)
		if msg == "" {
			return
		}
		if _, dup := s.serverWarningSeen[msg]; dup {
			return
		}
		s.serverWarningSeen[msg] = struct{}{}
		s.serverWarnings = append(s.serverWarnings, msg)
	}
	for _, h := range headers {
		if len(s.serverWarnings) >= maxServerWarnings {
			return
		}
		parsed, errs := utilnet.ParseWarningHeaders([]string{h})
		if len(parsed) == 0 && len(errs) > 0 {
			add(h)
			continue
		}
		for _, w := range parsed {
			add(w.Text)
		}
	}
}

func mergeServerWarnings(a, b []string) []string {
	if len(a) == 0 && len(b) == 0 {
		return nil
	}
	seen := map[string]struct{}{}
	out := make([]string, 0, min(len(a)+len(b), maxServerWarnings))
	for _, list := range [][]string{a, b} {
		for _, item := range list {
			if len(out) >= maxServerWarnings {
				return out
			}
			if _, ok := seen[item]; ok {
				continue
			}
			seen[item] = struct{}{}
			out = append(out, item)
		}
	}
	return out
}

func (s *clusterSession) clusterInfo() clusterVersionDTO {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := s.lastServerVersion
	if out.Compatibility == "" {
		out.Compatibility = "UNKNOWN"
		out.CompatibilityWarning = "Kubernetes server version could not be determined or parsed against Helm 4.3.x's tested compatibility window (Kubernetes 1.34-1.37). Operations proceed without blocking unless GuardrailPolicy.requireSupportedKubeVersion is enabled."
	}
	if len(s.serverWarnings) > 0 {
		out.ServerWarnings = slices.Clone(s.serverWarnings)
	}
	return out
}

// auditedClusterRoundTripper enforces session context cancellation/deadlines,
// response size bounds, read-only guards, and accurate mutation-attempt tracking.
type auditedClusterRoundTripper struct {
	base    http.RoundTripper
	session *clusterSession
}

func isMutatingHTTPMethod(method string) bool {
	switch method {
	case http.MethodPost, http.MethodPut, http.MethodPatch, http.MethodDelete:
		return true
	default:
		return false
	}
}

func isDryRunRequest(u *url.URL) bool {
	if u == nil {
		return false
	}
	for _, val := range u.Query()["dryRun"] {
		if val == "All" {
			return true
		}
	}
	return false
}

func (rt *auditedClusterRoundTripper) RoundTrip(req *http.Request) (*http.Response, error) {
	if err := rt.session.ctx.Err(); err != nil {
		return nil, err
	}
	cloned := req.Clone(rt.session.ctx)
	if rt.session.ssaFieldManager != "" && cloned.Method == http.MethodPatch &&
		strings.Contains(cloned.Header.Get("Content-Type"), "apply-patch") {
		q := cloned.URL.Query()
		q.Set("fieldManager", rt.session.ssaFieldManager)
		u := *cloned.URL
		u.RawQuery = q.Encode()
		cloned.URL = &u
	}
	if isMutatingHTTPMethod(cloned.Method) && !isDryRunRequest(cloned.URL) {
		if rt.session.readOnly {
			return nil, errClusterReadOnly
		}
		// Mark mutationAttempted BEFORE handing the mutating request to the network.
		rt.session.mutationAttempted.Store(true)
	}
	resp, err := rt.base.RoundTrip(cloned)
	if err != nil {
		return nil, err
	}
	if resp == nil || resp.Body == nil {
		return resp, nil
	}
	if warnings := resp.Header.Values("Warning"); len(warnings) > 0 {
		rt.session.recordServerWarnings(warnings)
	}
	resp.Header.Del("Warning")
	// Bound response reads; inspect K8s Status reason on >= 400 safely.
	if resp.StatusCode >= 400 {
		raw, rerr := io.ReadAll(io.LimitReader(resp.Body, 256<<10))
		_ = resp.Body.Close()
		var st metav1.Status
		reason := ""
		if rerr == nil && json.Unmarshal(raw, &st) == nil {
			reason = string(st.Reason)
		}
		if !strings.Contains(cloned.URL.Path, "/openapi/") {
			rt.session.recordStatus(resp.StatusCode, reason)
		}
		resp.Body = io.NopCloser(bytes.NewReader(raw))
		resp.ContentLength = int64(len(raw))
		return resp, nil
	}
	rt.session.recordStatus(0, "")
	// Do not buffer streaming watch responses; bound unary responses.
	if cloned.URL.Query().Get("watch") == "true" {
		return resp, nil
	}
	if resp.ContentLength > maxK8sResponseBytes {
		_ = resp.Body.Close()
		return nil, errors.New("kubernetes response exceeds 32 MiB limit")
	}
	resp.Body = &boundedReadCloser{rc: resp.Body, remaining: maxK8sResponseBytes}
	return resp, nil
}

type boundedReadCloser struct {
	rc        io.ReadCloser
	remaining int64
}

func (b *boundedReadCloser) Read(p []byte) (int, error) {
	if b.remaining <= 0 {
		var probe [1]byte
		n, err := b.rc.Read(probe[:])
		if n > 0 {
			return 0, errors.New("kubernetes response exceeds 32 MiB limit")
		}
		return 0, err
	}
	if int64(len(p)) > b.remaining {
		p = p[:b.remaining]
	}
	n, err := b.rc.Read(p)
	b.remaining -= int64(n)
	return n, err
}

func (b *boundedReadCloser) Close() error { return b.rc.Close() }

// classifyVersion classifies server compatibility against Helm 4.3.x's official
// Kubernetes 1.34-1.37 tested window while properly accepting vendor suffixes
// used by EKS (-eks-...), GKE (-gke....), ACK (-aliyun...), TKE, K3s (+k3s1), etc.
// Versions outside the window emit a non-blocking CompatibilityWarning; operations
// proceed unless GuardrailPolicy.requireSupportedKubeVersion is explicitly enabled.
func classifyVersion(v version.Info) clusterVersionDTO {
	out := clusterVersionDTO{
		Compatibility: "UNKNOWN",
		ServerVersion: v.GitVersion,
		Major:         v.Major,
		Minor:         v.Minor,
	}
	major, err1 := strconv.ParseUint(strings.TrimSpace(v.Major), 10, 64)
	minorStr := strings.TrimSuffix(strings.TrimSpace(v.Minor), "+")
	minor, err2 := strconv.ParseUint(minorStr, 10, 64)
	if err1 != nil || err2 != nil {
		// Fallback to parsing GitVersion when Major/Minor strings are absent.
		trimmed := strings.TrimPrefix(strings.TrimSpace(v.GitVersion), "v")
		if sv, err := semver.NewVersion(trimmed); err == nil {
			major, minor = sv.Major(), sv.Minor()
			out.Major = strconv.FormatUint(major, 10)
			out.Minor = strconv.FormatUint(minor, 10)
		} else {
			out.CompatibilityWarning = "Kubernetes server version could not be determined or parsed against Helm 4.3.x's tested compatibility window (Kubernetes 1.34-1.37). Operations proceed without blocking unless GuardrailPolicy.requireSupportedKubeVersion is enabled."
			return out
		}
	}
	verLabel := strings.TrimSpace(v.GitVersion)
	if verLabel == "" {
		verLabel = fmt.Sprintf("v%d.%d", major, minor)
	}
	// Mark unstable upstream alpha/beta/rc builds outside the official window,
	// while accepting vendor distribution suffixes (eks, gke, aliyun, tke, k3s, rke2, etc.).
	lower := strings.ToLower(v.GitVersion)
	if strings.Contains(lower, "-alpha") || strings.Contains(lower, "-beta") || strings.Contains(lower, "-rc") {
		out.Compatibility = "OUTSIDE_SUPPORTED_RANGE"
		out.CompatibilityWarning = fmt.Sprintf(
			"Kubernetes server version %s is a pre-release build outside Helm 4.3.x's tested compatibility window (Kubernetes 1.34-1.37). Operations proceed without blocking unless GuardrailPolicy.requireSupportedKubeVersion is enabled.",
			verLabel,
		)
		return out
	}
	if major == 1 && minor >= 34 && minor <= 37 {
		out.Compatibility = "WITHIN_SUPPORTED_RANGE"
		return out
	}
	out.Compatibility = "OUTSIDE_SUPPORTED_RANGE"
	switch {
	case major < 1 || (major == 1 && minor < 22):
		out.CompatibilityWarning = fmt.Sprintf(
			"Kubernetes server version %s is older than Helm 4.3.x's tested compatibility window (Kubernetes 1.34-1.37). Operations proceed without blocking unless GuardrailPolicy.requireSupportedKubeVersion is enabled; clusters older than 1.22 may require serverSideApply=false, disableOpenApiValidation=true, or waitStrategy=LEGACY/HOOK_ONLY.",
			verLabel,
		)
	case major == 1 && minor < 27:
		out.CompatibilityWarning = fmt.Sprintf(
			"Kubernetes server version %s is older than Helm 4.3.x's tested compatibility window (Kubernetes 1.34-1.37). Operations proceed without blocking unless GuardrailPolicy.requireSupportedKubeVersion is enabled; clusters older than 1.27 may require disableOpenApiValidation=true if OpenAPI v3 validation is unavailable.",
			verLabel,
		)
	case major == 1 && minor < 34:
		out.CompatibilityWarning = fmt.Sprintf(
			"Kubernetes server version %s is older than Helm 4.3.x's tested compatibility window (Kubernetes 1.34-1.37). Operations proceed without blocking unless GuardrailPolicy.requireSupportedKubeVersion is enabled.",
			verLabel,
		)
	default:
		out.CompatibilityWarning = fmt.Sprintf(
			"Kubernetes server version %s is newer than Helm 4.3.x's tested compatibility window (Kubernetes 1.34-1.37). Operations proceed without blocking unless GuardrailPolicy.requireSupportedKubeVersion is enabled.",
			verLabel,
		)
	}
	return out
}

func (s *clusterSession) clientset() (*kubernetes.Clientset, error) {
	return kubernetes.NewForConfig(s.restConfig)
}

func (s *clusterSession) dynamicClient() (dynamic.Interface, error) {
	return dynamic.NewForConfig(s.restConfig)
}

func (s *clusterSession) probeVersion() (clusterVersionDTO, error) {
	s.mu.Lock()
	if s.probed {
		s.mu.Unlock()
		return s.clusterInfo(), nil
	}
	s.mu.Unlock()
	cs, err := s.clientset()
	if err != nil {
		return clusterVersionDTO{Compatibility: "UNKNOWN"}, err
	}
	vi, err := cs.Discovery().ServerVersion()
	if err != nil {
		return clusterVersionDTO{Compatibility: "UNKNOWN"}, err
	}
	classified := classifyVersion(*vi)
	s.mu.Lock()
	s.lastServerVersion = classified
	s.probed = true
	s.mu.Unlock()
	return s.clusterInfo(), nil
}

// clusterRESTClientGetter adapts clusterSession to Helm's action.Configuration.Init.
type clusterRESTClientGetter struct {
	session   *clusterSession
	namespace string
	mu        sync.Mutex
	discovery discovery.CachedDiscoveryInterface
	mapper    meta.RESTMapper
}

var _ genericclioptions.RESTClientGetter = (*clusterRESTClientGetter)(nil)

func (g *clusterRESTClientGetter) ToRESTConfig() (*rest.Config, error) {
	return rest.CopyConfig(g.session.restConfig), nil
}

func (g *clusterRESTClientGetter) ToDiscoveryClient() (discovery.CachedDiscoveryInterface, error) {
	g.mu.Lock()
	defer g.mu.Unlock()
	if g.discovery != nil {
		return g.discovery, nil
	}
	dc, err := discovery.NewDiscoveryClientForConfig(g.session.restConfig)
	if err != nil {
		return nil, err
	}
	g.discovery = memory.NewMemCacheClient(dc)
	return g.discovery, nil
}

func (g *clusterRESTClientGetter) ToRESTMapper() (meta.RESTMapper, error) {
	g.mu.Lock()
	defer g.mu.Unlock()
	if g.mapper != nil {
		return g.mapper, nil
	}
	dc, err := discovery.NewDiscoveryClientForConfig(g.session.restConfig)
	if err != nil {
		return nil, err
	}
	cached := memory.NewMemCacheClient(dc)
	g.discovery = cached
	deferred := restmapper.NewDeferredDiscoveryRESTMapper(cached)
	g.mapper = restmapper.NewShortcutExpander(deferred, cached, nil)
	return g.mapper, nil
}

func (g *clusterRESTClientGetter) ToRawKubeConfigLoader() clientcmd.ClientConfig {
	return &staticNamespaceClientConfig{namespace: g.namespace, restCfg: g.session.restConfig}
}

type staticNamespaceClientConfig struct {
	namespace string
	restCfg   *rest.Config
}

func (c *staticNamespaceClientConfig) RawConfig() (clientcmdapi.Config, error) {
	return *clientcmdapi.NewConfig(), nil
}
func (c *staticNamespaceClientConfig) ClientConfig() (*rest.Config, error) {
	return rest.CopyConfig(c.restCfg), nil
}
func (c *staticNamespaceClientConfig) Namespace() (string, bool, error) {
	return c.namespace, c.namespace != "", nil
}
func (c *staticNamespaceClientConfig) ConfigAccess() clientcmd.ConfigAccess {
	return clientcmd.NewDefaultClientConfigLoadingRules()
}

type readOnlyStorageDriver struct {
	inner driver.Driver
}

func (d *readOnlyStorageDriver) Name() string                             { return d.inner.Name() }
func (d *readOnlyStorageDriver) Get(key string) (release.Releaser, error) { return d.inner.Get(key) }
func (d *readOnlyStorageDriver) List(filter func(release.Releaser) bool) ([]release.Releaser, error) {
	return d.inner.List(filter)
}
func (d *readOnlyStorageDriver) Query(labels map[string]string) ([]release.Releaser, error) {
	return d.inner.Query(labels)
}
func (d *readOnlyStorageDriver) Create(string, release.Releaser) error { return errClusterReadOnly }
func (d *readOnlyStorageDriver) Update(string, release.Releaser) error { return errClusterReadOnly }
func (d *readOnlyStorageDriver) Delete(string) (release.Releaser, error) {
	return nil, errClusterReadOnly
}

func getOrOpenSQLDriver(connStr, namespace string) (*driver.SQL, error) {
	cacheKey := sha256Hex([]byte(connStr + "\x00" + namespace))
	sqlDriverCacheMu.Lock()
	if existing, ok := sqlDriverCache[cacheKey]; ok {
		sqlDriverCacheMu.Unlock()
		return existing, nil
	}
	if pending, ok := sqlDriverPending[cacheKey]; ok {
		sqlDriverCacheMu.Unlock()
		<-pending.done
		return pending.drv, pending.err
	}
	if len(sqlDriverCache)+len(sqlDriverPending) >= maxSQLDriverCacheSize {
		sqlDriverCacheMu.Unlock()
		return nil, errSQLDriverCacheFull
	}
	call := &sqlDriverCall{done: make(chan struct{})}
	sqlDriverPending[cacheKey] = call
	sqlDriverCacheMu.Unlock()

	drv, err := driver.NewSQL(connStr, namespace)
	if err != nil {
		// Never leak raw connection string or credentials from pq errors!
		call.err = errSQLStorageError
	} else {
		drv.SetLogger(slog.NewTextHandler(io.Discard, nil))
		call.drv = drv
	}

	sqlDriverCacheMu.Lock()
	delete(sqlDriverPending, cacheKey)
	if call.err == nil {
		sqlDriverCache[cacheKey] = call.drv
	}
	close(call.done)
	sqlDriverCacheMu.Unlock()
	return call.drv, call.err
}

func (s *clusterSession) actionConfig(namespace string) (*action.Configuration, error) {
	getter := &clusterRESTClientGetter{session: s, namespace: namespace}
	cfg := new(action.Configuration)
	cfg.SetLogger(slog.NewTextHandler(io.Discard, nil))
	if s.storageDriver == "sql" {
		// Initialize KubeClient without touching process-wide HELM_DRIVER_SQL_CONNECTION_STRING!
		if err := cfg.Init(getter, namespace, "memory"); err != nil {
			return nil, err
		}
		sqlDrv, err := getOrOpenSQLDriver(s.sqlConnectionString, namespace)
		if err != nil {
			return nil, err
		}
		var d driver.Driver = sqlDrv
		if s.readOnly {
			d = &readOnlyStorageDriver{inner: sqlDrv}
		}
		cfg.Releases = storage.Init(d)
		return cfg, nil
	}
	if err := cfg.Init(getter, namespace, s.storageDriver); err != nil {
		return nil, err
	}
	return cfg, nil
}

func classifyClusterError(s *clusterSession, err error, isMutation bool) envelope {
	httpStatus := 0
	k8sReason := ""
	attempted := false
	if s != nil {
		attempted = s.mutationAttempted.Load()
	}
	var statusErr *apierrors.StatusError
	if errors.As(err, &statusErr) && statusErr != nil {
		httpStatus = int(statusErr.ErrStatus.Code)
		k8sReason = string(statusErr.ErrStatus.Reason)
	} else if s != nil {
		httpStatus, k8sReason = s.diagnosticStatus()
	}

	code := "CLUSTER_ERROR"
	msg := "Cluster operation failed."
	switch {
	case errors.Is(err, errClusterReadOnly):
		code = "POLICY_VIOLATION"
		msg = "Read-only cluster operation attempted a mutating request."
	case errors.Is(err, errClusterExecBlocked):
		code = "INVALID_REQUEST"
		msg = "Kubeconfig exec/auth-provider credential plugins are disabled."
	case errors.Is(err, errClusterConfig):
		code = "INVALID_REQUEST"
		msg = "Invalid cluster connection configuration."
	case errors.Is(err, errSQLStorageError):
		code = "CLUSTER_UNREACHABLE"
		msg = "Could not connect to or initialize the Helm SQL storage backend."
	case errors.Is(err, errSQLDriverCacheFull):
		code = "INPUT_LIMIT"
		msg = "SQL storage driver cache capacity reached."
	case errors.Is(err, context.Canceled):
		code = "CANCELLED"
		msg = "Cluster operation was cancelled."
	case errors.Is(err, context.DeadlineExceeded):
		code = "CLUSTER_TIMEOUT"
		msg = "Cluster operation exceeded configured timeout."
	case httpStatus == http.StatusUnauthorized || k8sReason == "Unauthorized":
		code = "CLUSTER_UNAUTHORIZED"
		msg = "Kubernetes API rejected credentials (HTTP 401)."
	case httpStatus == http.StatusForbidden || k8sReason == "Forbidden":
		code = "CLUSTER_FORBIDDEN"
		msg = "Kubernetes API denied permission (HTTP 403)."
	case errors.Is(err, driver.ErrReleaseNotFound):
		code = "RELEASE_NOT_FOUND"
		msg = "Helm release was not found."
	case httpStatus == http.StatusNotFound || k8sReason == "NotFound":
		if err != nil && strings.Contains(strings.ToLower(err.Error()), "release: not found") {
			code = "RELEASE_NOT_FOUND"
			msg = "Helm release was not found."
		} else {
			code = "CLUSTER_ERROR"
			msg = "Requested Kubernetes resource was not found (HTTP 404)."
		}
	case httpStatus == http.StatusConflict || k8sReason == "Conflict":
		code = "CONFLICT"
		msg = "Kubernetes API reported a resource conflict (HTTP 409)."
	case httpStatus == http.StatusUnprocessableEntity || k8sReason == "Invalid":
		code = "CLUSTER_ERROR"
		msg = "Kubernetes API rejected the resource manifest as invalid (HTTP 422)."
	default:
		if err != nil {
			lower := strings.ToLower(err.Error())
			switch {
			case strings.Contains(lower, "release: not found"):
				code = "RELEASE_NOT_FOUND"
				msg = "Helm release was not found."
			case strings.Contains(lower, "cannot reuse a name that is still in use") || strings.Contains(lower, "cannot re-use a name that is still in use"):
				code = "RELEASE_ALREADY_EXISTS"
				msg = "A Helm release with this name already exists."
			case strings.Contains(lower, "x509:") || strings.Contains(lower, "tls:"):
				code = "CLUSTER_UNREACHABLE"
				msg = "TLS handshake or certificate verification failed."
			case strings.Contains(lower, "connection refused") || strings.Contains(lower, "no such host") || strings.Contains(lower, "dial tcp"):
				code = "CLUSTER_UNREACHABLE"
				msg = "Could not connect to the Kubernetes API server."
			case strings.Contains(lower, "deadline exceeded") || strings.Contains(lower, "timeout"):
				code = "CLUSTER_TIMEOUT"
				msg = "Cluster request timed out."
			}
		}
	}

	if isMutation {
		return failMutation(code, msg, attempted, httpStatus, k8sReason, nil)
	}
	return envelope{Error: &apiError{
		Code:       code,
		Message:    msg,
		HTTPStatus: httpStatus,
		K8sReason:  k8sReason,
	}}
}

// --- clusterCapabilities ---

type clusterCapabilitiesRequest struct {
	Connection clusterConnectionInput `json:"connection"`
}

type clusterCapabilitiesResult struct {
	Cluster     clusterVersionDTO `json:"cluster"`
	APIVersions []string          `json:"apiVersions"`
}

func handleClusterCapabilities(ctx context.Context, raw json.RawMessage) envelope {
	var req clusterCapabilitiesRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid clusterCapabilities request.")
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	if _, err := session.probeVersion(); err != nil {
		return classifyClusterError(session, err, false)
	}
	cs, err := session.clientset()
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	_, resourceLists, err := cs.Discovery().ServerGroupsAndResources()
	if err != nil && len(resourceLists) == 0 {
		return classifyClusterError(session, err, false)
	}
	seen := map[string]struct{}{}
	var versions []string
	for _, list := range resourceLists {
		if list == nil || list.GroupVersion == "" {
			continue
		}
		if _, ok := seen[list.GroupVersion]; !ok {
			seen[list.GroupVersion] = struct{}{}
			versions = append(versions, list.GroupVersion)
		}
		for _, r := range list.APIResources {
			if r.Kind == "" || strings.Contains(r.Name, "/") {
				continue
			}
			gvKind := list.GroupVersion + "/" + r.Kind
			if _, ok := seen[gvKind]; !ok {
				seen[gvKind] = struct{}{}
				versions = append(versions, gvKind)
			}
		}
	}
	return okEnvelope(clusterCapabilitiesResult{
		Cluster:     session.clusterInfo(),
		APIVersions: versions,
	})
}
