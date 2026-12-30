// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"compress/gzip"
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"net/url"
	"path"
	"slices"
	"strings"
	"time"

	"github.com/Masterminds/semver/v3"
	"helm.sh/helm/v4/pkg/chart/loader/archive"
	v2 "helm.sh/helm/v4/pkg/chart/v2"
	"helm.sh/helm/v4/pkg/chart/v2/loader"
	repo "helm.sh/helm/v4/pkg/repo/v1"
	"sigs.k8s.io/yaml"
)

const (
	repoIndexMaxBytes    = 16 << 20
	repoMaxVersions      = 100_000
	repoMaxRedirects     = 5
	defaultRepoTimeoutMs = 30_000
	maxRepoTimeoutMs     = 120_000
)

type repoAuthInput struct {
	Type     string `json:"type,omitempty"` // ANONYMOUS | BASIC | BEARER
	Username string `json:"username,omitempty"`
	Password string `json:"password,omitempty"`
	Token    string `json:"token,omitempty"`
}

type repositoryConnectionInput struct {
	BaseURL                string        `json:"baseUrl"`
	Auth                   repoAuthInput `json:"auth,omitempty"`
	CACertificatePEM       string        `json:"caCertificatePem,omitempty"`
	ClientCertPEM          string        `json:"clientCertificatePem,omitempty"`
	ClientKeyPEM           string        `json:"clientKeyPem,omitempty"`
	InsecureSkipVerify     bool          `json:"insecureSkipVerify,omitempty"`
	AllowInsecureHTTP      bool          `json:"allowInsecureHttp,omitempty"`
	AllowRedirects         *bool         `json:"allowRedirects,omitempty"`
	AllowedArtifactOrigins []string      `json:"allowedArtifactOrigins,omitempty"`
	ProxyURL               string        `json:"proxyUrl,omitempty"`
	TimeoutMillis          int           `json:"timeoutMillis,omitempty"`
}

type repoClient struct {
	base              *url.URL
	sameOrigin        string
	allowedOrigins    map[string]bool
	allowRedirects    bool
	auth              repoAuthInput
	transport         *http.Transport
	httpClient        *http.Client
	crossOriginTr     *http.Transport
	crossOriginClient *http.Client
	lastHTTPStatus    int
}

func canonicalOrigin(u *url.URL) string {
	scheme := strings.ToLower(u.Scheme)
	host := strings.ToLower(u.Hostname())
	port := u.Port()
	if (scheme == "https" && port == "443") || (scheme == "http" && port == "80") {
		port = ""
	}
	if port != "" {
		return scheme + "://" + host + ":" + port
	}
	return scheme + "://" + host
}

func newRepoClient(conn repositoryConnectionInput) (*repoClient, error) {
	u, err := url.Parse(strings.TrimSpace(conn.BaseURL))
	if err != nil || u.Host == "" || u.User != nil || u.RawQuery != "" || u.Fragment != "" {
		return nil, errors.New("invalid repository baseUrl")
	}
	scheme := strings.ToLower(u.Scheme)
	if scheme != "https" && !(scheme == "http" && conn.AllowInsecureHTTP) {
		return nil, errors.New("repository baseUrl must use https unless allowInsecureHttp=true")
	}
	timeoutMs := conn.TimeoutMillis
	if timeoutMs == 0 {
		timeoutMs = defaultRepoTimeoutMs
	}
	if timeoutMs < 1 || timeoutMs > maxRepoTimeoutMs {
		return nil, errors.New("repository timeout must be 1..120000 ms")
	}
	timeout := time.Duration(timeoutMs) * time.Millisecond

	tlsCfg := &tls.Config{
		MinVersion:         tls.VersionTLS12,
		InsecureSkipVerify: conn.InsecureSkipVerify, //nolint:gosec // explicit opt-in by caller
	}
	if !conn.InsecureSkipVerify && conn.CACertificatePEM != "" {
		pool, err := parseExplicitCertPool(conn.CACertificatePEM)
		if err != nil {
			return nil, errors.New("invalid repository caCertificatePem")
		}
		tlsCfg.RootCAs = pool
	}
	if conn.ClientCertPEM != "" || conn.ClientKeyPEM != "" {
		if conn.ClientCertPEM == "" || conn.ClientKeyPEM == "" {
			return nil, errors.New("both clientCertificatePem and clientKeyPem are required for repository mTLS")
		}
		cert, err := tls.X509KeyPair([]byte(conn.ClientCertPEM), []byte(conn.ClientKeyPEM))
		if err != nil {
			return nil, errors.New("invalid repository mTLS client certificate or key")
		}
		tlsCfg.Certificates = []tls.Certificate{cert}
	}

	var proxyFunc func(*http.Request) (*url.URL, error)
	if conn.ProxyURL != "" {
		pu, err := url.Parse(conn.ProxyURL)
		if err != nil || (pu.Scheme != "http" && pu.Scheme != "https") || pu.Host == "" {
			return nil, errors.New("invalid repository proxyUrl")
		}
		proxyFunc = http.ProxyURL(pu)
	}

	sameOrigin := canonicalOrigin(u)
	allowed := map[string]bool{sameOrigin: true}
	for _, rawOrigin := range conn.AllowedArtifactOrigins {
		ou, err := url.Parse(strings.TrimSpace(rawOrigin))
		if err != nil || ou.Host == "" || ou.Path != "" && ou.Path != "/" || ou.User != nil {
			return nil, errors.New("invalid allowedArtifactOrigins entry")
		}
		oscheme := strings.ToLower(ou.Scheme)
		if oscheme != "https" && !(oscheme == "http" && conn.AllowInsecureHTTP) {
			return nil, errors.New("allowedArtifactOrigins must use https unless allowInsecureHttp=true")
		}
		allowed[canonicalOrigin(ou)] = true
	}

	allowRedirects := true
	if conn.AllowRedirects != nil {
		allowRedirects = *conn.AllowRedirects
	}

	tr := &http.Transport{
		Proxy:                  proxyFunc,
		DialContext:            (&net.Dialer{Timeout: min(timeout, 30*time.Second), KeepAlive: 30 * time.Second}).DialContext,
		ForceAttemptHTTP2:      true,
		TLSClientConfig:        tlsCfg,
		TLSHandshakeTimeout:    min(timeout, 15*time.Second),
		ResponseHeaderTimeout:  timeout,
		MaxIdleConns:           8,
		MaxIdleConnsPerHost:    8,
		MaxResponseHeaderBytes: 64 << 10,
	}
	// Separate transport without client certificates so cross-origin redirects
	// (e.g., CDN/object storage) never receive the repository's mTLS identity.
	crossTLS := tlsCfg.Clone()
	crossTLS.Certificates = nil
	crossTLS.GetClientCertificate = nil
	crossTr := &http.Transport{
		Proxy:                  proxyFunc,
		DialContext:            (&net.Dialer{Timeout: min(timeout, 30*time.Second), KeepAlive: 30 * time.Second}).DialContext,
		ForceAttemptHTTP2:      true,
		TLSClientConfig:        crossTLS,
		TLSHandshakeTimeout:    min(timeout, 15*time.Second),
		ResponseHeaderTimeout:  timeout,
		MaxIdleConns:           8,
		MaxIdleConnsPerHost:    8,
		MaxResponseHeaderBytes: 64 << 10,
	}
	noAutoRedirect := func(req *http.Request, via []*http.Request) error {
		return http.ErrUseLastResponse // handled explicitly in rc.get() for origin & credential safety
	}
	rc := &repoClient{
		base:           u,
		sameOrigin:     sameOrigin,
		allowedOrigins: allowed,
		allowRedirects: allowRedirects,
		auth:           conn.Auth,
		transport:      tr,
		crossOriginTr:  crossTr,
	}
	rc.httpClient = &http.Client{
		Timeout:       timeout,
		Transport:     tr,
		CheckRedirect: noAutoRedirect,
	}
	rc.crossOriginClient = &http.Client{
		Timeout:       timeout,
		Transport:     crossTr,
		CheckRedirect: noAutoRedirect,
	}
	return rc, nil
}

func (rc *repoClient) close() {
	rc.transport.CloseIdleConnections()
	if rc.crossOriginTr != nil {
		rc.crossOriginTr.CloseIdleConnections()
	}
}

func (rc *repoClient) attachAuth(req *http.Request, target *url.URL) {
	// Only send credentials to the exact primary repository origin over HTTPS
	// (or explicitly allowed HTTP when allowInsecureHttp is enabled on the primary origin).
	if canonicalOrigin(target) != rc.sameOrigin {
		return
	}
	switch strings.ToUpper(rc.auth.Type) {
	case "BASIC":
		req.SetBasicAuth(rc.auth.Username, rc.auth.Password)
	case "BEARER":
		if rc.auth.Token != "" {
			req.Header.Set("Authorization", "Bearer "+rc.auth.Token)
		}
	}
}

func (rc *repoClient) get(ctx context.Context, rawURL string, maxBytes int64) ([]byte, int, error) {
	currentURL := rawURL
	for hop := 0; hop <= repoMaxRedirects; hop++ {
		u, err := url.Parse(currentURL)
		if err != nil || u.Host == "" {
			return nil, 0, errors.New("POLICY_DENIED")
		}
		origin := canonicalOrigin(u)
		// On initial request or redirect: verify origin is same-origin or allowed.
		if !rc.allowedOrigins[origin] {
			// When allowRedirects is enabled, allow HTTPS CDN redirect targets without forwarding auth.
			if !(hop > 0 && rc.allowRedirects && strings.EqualFold(u.Scheme, "https")) {
				return nil, 0, errors.New("POLICY_DENIED")
			}
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, u.String(), nil)
		if err != nil {
			return nil, 0, err
		}
		req.Header.Set("User-Agent", "helm-sdk-java")
		req.Header.Set("Accept-Encoding", "gzip, identity")
		client := rc.crossOriginClient
		if origin == rc.sameOrigin {
			rc.attachAuth(req, u)
			client = rc.httpClient
		}
		resp, err := client.Do(req)
		if err != nil {
			return nil, 0, err
		}
		rc.lastHTTPStatus = resp.StatusCode

		if resp.StatusCode >= 300 && resp.StatusCode < 400 {
			loc := resp.Header.Get("Location")
			_ = resp.Body.Close()
			if !rc.allowRedirects || loc == "" || hop == repoMaxRedirects {
				return nil, resp.StatusCode, errors.New("POLICY_DENIED")
			}
			nextU, err := u.Parse(loc)
			if err != nil {
				return nil, resp.StatusCode, errors.New("POLICY_DENIED")
			}
			// Never downgrade HTTPS -> HTTP across redirect.
			if strings.EqualFold(u.Scheme, "https") && !strings.EqualFold(nextU.Scheme, "https") {
				return nil, resp.StatusCode, errors.New("POLICY_DENIED")
			}
			currentURL = nextU.String()
			continue
		}

		if resp.StatusCode != http.StatusOK {
			_ = resp.Body.Close()
			return nil, resp.StatusCode, errors.New("HTTP_ERROR")
		}

		var reader io.Reader = resp.Body
		enc := strings.ToLower(strings.TrimSpace(resp.Header.Get("Content-Encoding")))
		var gz *gzip.Reader
		if enc == "gzip" {
			gz, err = gzip.NewReader(resp.Body)
			if err != nil {
				_ = resp.Body.Close()
				return nil, resp.StatusCode, errors.New("INDEX_INVALID")
			}
			reader = gz
		} else if enc != "" && enc != "identity" {
			_ = resp.Body.Close()
			return nil, resp.StatusCode, errors.New("UNAVAILABLE")
		}

		data, rerr := io.ReadAll(io.LimitReader(reader, maxBytes+1))
		if gz != nil {
			_ = gz.Close()
		}
		_ = resp.Body.Close()
		if int64(len(data)) > maxBytes {
			return nil, resp.StatusCode, errors.New("INPUT_LIMIT")
		}
		if rerr != nil {
			return nil, resp.StatusCode, rerr
		}
		return data, resp.StatusCode, nil
	}
	return nil, 0, errors.New("POLICY_DENIED")
}

func (rc *repoClient) fetchIndex(ctx context.Context, expectedSHA string, strictIndex bool) (*repo.IndexFile, string, envelope) {
	indexURL := *rc.base
	if !strings.HasSuffix(indexURL.Path, "/") {
		indexURL.Path += "/"
	}
	indexURL.Path += "index.yaml"

	raw, status, err := rc.get(ctx, indexURL.String(), repoIndexMaxBytes)
	if err != nil {
		return nil, "", repoErrorEnvelope(err, status)
	}
	actualSHA := sha256Hex(raw)
	if expectedSHA != "" && actualSHA != expectedSHA {
		return nil, "", fail("DIGEST_MISMATCH", "Repository index.yaml SHA-256 did not match expectedIndexSha256.")
	}
	var idx repo.IndexFile
	if strictIndex {
		if err := yaml.UnmarshalStrict(raw, &idx); err != nil {
			return nil, "", fail("INDEX_INVALID", "Repository index.yaml failed strict schema parsing.")
		}
	} else {
		if err := yaml.Unmarshal(raw, &idx); err != nil {
			return nil, "", fail("INDEX_INVALID", "Repository index.yaml could not be parsed.")
		}
	}
	if idx.Entries == nil {
		idx.Entries = map[string]repo.ChartVersions{}
	}
	totalVersions := 0
	for _, vers := range idx.Entries {
		totalVersions += len(vers)
		if totalVersions > repoMaxVersions {
			return nil, "", fail("INPUT_LIMIT", "Repository index exceeds 100,000 chart versions.")
		}
	}
	idx.SortEntries()
	return &idx, actualSHA, envelope{OK: true}
}

func repoErrorEnvelope(err error, status int) envelope {
	switch {
	case errors.Is(err, context.Canceled):
		return fail("CANCELLED", "Repository request was cancelled.")
	case errors.Is(err, context.DeadlineExceeded):
		return fail("TIMEOUT", "Repository request timed out.")
	case status == http.StatusUnauthorized || status == http.StatusForbidden:
		return envelope{Error: &apiError{Code: "REPOSITORY_UNAUTHORIZED", Message: "Repository rejected credentials.", HTTPStatus: status}}
	case status == http.StatusNotFound:
		return envelope{Error: &apiError{Code: "REPOSITORY_NOT_FOUND", Message: "Repository resource was not found.", HTTPStatus: status}}
	case err != nil && err.Error() == "POLICY_DENIED":
		return envelope{Error: &apiError{Code: "REPOSITORY_POLICY_DENIED", Message: "Repository URL or redirect violated connection policy.", HTTPStatus: status}}
	case err != nil && err.Error() == "INPUT_LIMIT":
		return fail("INPUT_LIMIT", "Repository response exceeded size limit.")
	case err != nil && err.Error() == "INDEX_INVALID":
		return fail("INDEX_INVALID", "Repository index.yaml is invalid.")
	default:
		return envelope{Error: &apiError{Code: "REPOSITORY_UNAVAILABLE", Message: "Repository endpoint was unavailable.", HTTPStatus: status}}
	}
}

// --- searchRepositoryCharts ---

type searchRepoRequest struct {
	Connection          repositoryConnectionInput `json:"connection"`
	Query               string                    `json:"query,omitempty"`
	VersionMode         string                    `json:"versionMode,omitempty"` // LATEST_ONLY | ALL_VERSIONS
	IncludeDevel        bool                      `json:"includeDevel,omitempty"`
	ExpectedIndexSHA256 string                    `json:"expectedIndexSha256,omitempty"`
	StrictIndex         bool                      `json:"strictIndex,omitempty"`
	Limit               int                       `json:"limit,omitempty"`
	Offset              int                       `json:"offset,omitempty"`
}

type repoChartEntryDTO struct {
	Name        string `json:"name"`
	Version     string `json:"version"`
	AppVersion  string `json:"appVersion,omitempty"`
	Description string `json:"description,omitempty"`
	Digest      string `json:"digest,omitempty"`
	Deprecated  bool   `json:"deprecated,omitempty"`
	URLCount    int    `json:"urlCount"`
}

type searchRepoResult struct {
	IndexSHA256 string              `json:"indexSha256"`
	Total       int                 `json:"total"`
	Entries     []repoChartEntryDTO `json:"entries"`
}

func handleSearchRepository(ctx context.Context, raw json.RawMessage) envelope {
	var req searchRepoRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid searchRepositoryCharts request.")
	}
	if req.Limit < 0 || req.Offset < 0 {
		return fail("INVALID_REQUEST", "searchRepositoryCharts limit and offset must be >= 0.")
	}
	rc, err := newRepoClient(req.Connection)
	if err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	defer rc.close()

	idx, idxSHA, statusEnv := rc.fetchIndex(ctx, req.ExpectedIndexSHA256, req.StrictIndex)
	if !statusEnv.OK {
		return statusEnv
	}
	q := strings.ToLower(strings.TrimSpace(req.Query))
	allVersions := strings.EqualFold(req.VersionMode, "ALL_VERSIONS")

	var matched []repoChartEntryDTO
	chartNames := make([]string, 0, len(idx.Entries))
	for name := range idx.Entries {
		chartNames = append(chartNames, name)
	}
	slices.Sort(chartNames)

	for _, name := range chartNames {
		versions := idx.Entries[name]
		for _, cv := range versions {
			if cv == nil || cv.Metadata == nil || cv.Name == "" || cv.Version == "" {
				continue
			}
			sv, err := semver.NewVersion(cv.Version)
			if err != nil {
				continue
			}
			if !req.IncludeDevel && sv.Prerelease() != "" {
				continue
			}
			if q != "" && !strings.Contains(strings.ToLower(cv.Name), q) && !strings.Contains(strings.ToLower(cv.Description), q) {
				continue
			}
			matched = append(matched, repoChartEntryDTO{
				Name:        cv.Name,
				Version:     cv.Version,
				AppVersion:  cv.AppVersion,
				Description: cv.Description,
				Digest:      strings.TrimPrefix(strings.ToLower(cv.Digest), "sha256:"),
				Deprecated:  cv.Deprecated,
				URLCount:    len(cv.URLs),
			})
			if !allVersions {
				break
			}
		}
	}

	total := len(matched)
	offset := max(req.Offset, 0)
	if offset >= len(matched) {
		matched = []repoChartEntryDTO{}
	} else {
		matched = matched[offset:]
		if req.Limit > 0 && len(matched) > req.Limit {
			matched = matched[:req.Limit]
		}
	}
	return okEnvelope(searchRepoResult{
		IndexSHA256: idxSHA,
		Total:       total,
		Entries:     matched,
	})
}

// --- resolveRepositoryChart ---

type resolveRepoRequest struct {
	Connection          repositoryConnectionInput `json:"connection"`
	ChartName           string                    `json:"chartName"`
	Version             string                    `json:"version,omitempty"` // exact or semver constraint; empty = latest stable
	IncludeDevel        bool                      `json:"includeDevel,omitempty"`
	ExpectedIndexSHA256 string                    `json:"expectedIndexSha256,omitempty"`
	StrictIndex         bool                      `json:"strictIndex,omitempty"`
}

type resolveRepoResult struct {
	IndexSHA256 string            `json:"indexSha256"`
	Entry       repoChartEntryDTO `json:"entry"`
}

func resolveFromIndex(idx *repo.IndexFile, chartName, versionExpr string, includeDevel bool) (*repo.ChartVersion, error) {
	constraint := versionExpr
	if constraint == "" && includeDevel {
		constraint = ">0.0.0-0"
	}
	cv, err := idx.Get(chartName, constraint)
	if err != nil {
		return nil, err
	}
	return cv, nil
}

func handleResolveRepository(ctx context.Context, raw json.RawMessage) envelope {
	var req resolveRepoRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid resolveRepositoryChart request.")
	}
	if req.ChartName == "" {
		return failDetails("INVALID_REQUEST", "chartName is required.", map[string]string{"field": "chartName"})
	}
	rc, err := newRepoClient(req.Connection)
	if err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	defer rc.close()

	idx, idxSHA, statusEnv := rc.fetchIndex(ctx, req.ExpectedIndexSHA256, req.StrictIndex)
	if !statusEnv.OK {
		return statusEnv
	}
	cv, err := resolveFromIndex(idx, req.ChartName, req.Version, req.IncludeDevel)
	if err != nil || cv == nil {
		return fail("REPOSITORY_NOT_FOUND", "No matching chart version was found in repository index.")
	}
	return okEnvelope(resolveRepoResult{
		IndexSHA256: idxSHA,
		Entry: repoChartEntryDTO{
			Name:        cv.Name,
			Version:     cv.Version,
			AppVersion:  cv.AppVersion,
			Description: cv.Description,
			Digest:      strings.TrimPrefix(strings.ToLower(cv.Digest), "sha256:"),
			Deprecated:  cv.Deprecated,
			URLCount:    len(cv.URLs),
		},
	})
}

// --- pullRepositoryChart ---

type pullRepoRequest struct {
	Connection          repositoryConnectionInput `json:"connection"`
	ChartName           string                    `json:"chartName"`
	Version             string                    `json:"version,omitempty"`
	IncludeDevel        bool                      `json:"includeDevel,omitempty"`
	ExpectedIndexSHA256 string                    `json:"expectedIndexSha256,omitempty"`
	ExpectedChartSHA256 string                    `json:"expectedChartSha256,omitempty"`
	IntegrityPolicy     string                    `json:"integrityPolicy,omitempty"` // REQUIRE_PIN | VERIFY_IF_PRESENT
	StrictIndex         bool                      `json:"strictIndex,omitempty"`
	FetchProvenance     bool                      `json:"fetchProvenance,omitempty"`
}

type pullRepoResult struct {
	IndexSHA256      string        `json:"indexSha256"`
	ChartName        string        `json:"chartName"`
	Version          string        `json:"version"`
	Archive          packageResult `json:"archive"`
	ProvenanceBase64 []byte        `json:"provenanceBase64,omitempty"`
	ProvenanceSHA256 string        `json:"provenanceSha256,omitempty"`
}

func resolveChartDownloadURL(base *url.URL, rawRef string) (string, error) {
	trimmed := strings.TrimSpace(rawRef)
	if trimmed == "" {
		return "", errors.New("empty chart url")
	}
	ref, err := url.Parse(trimmed)
	if err != nil {
		return "", err
	}
	if ref.IsAbs() {
		return ref.String(), nil
	}
	// Properly normalize relative URLs like "./charts/app-1.0.0.tgz" against baseUrl.
	baseCopy := *base
	if !strings.HasSuffix(baseCopy.Path, "/") {
		baseCopy.Path += "/"
	}
	resolved := baseCopy.ResolveReference(ref)
	resolved.Path = path.Clean(resolved.Path)
	return resolved.String(), nil
}

func resolveProvenanceURL(chartURL string) (string, error) {
	u, err := url.Parse(strings.TrimSpace(chartURL))
	if err != nil || u.Host == "" {
		return "", errors.New("invalid chart url for provenance")
	}
	u.Path += ".prov"
	u.RawPath = ""
	u.Fragment = ""
	return u.String(), nil
}

func handlePullRepository(ctx context.Context, raw json.RawMessage) envelope {
	var req pullRepoRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid pullRepositoryChart request.")
	}
	if req.ChartName == "" {
		return failDetails("INVALID_REQUEST", "chartName is required.", map[string]string{"field": "chartName"})
	}
	rc, err := newRepoClient(req.Connection)
	if err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	defer rc.close()

	idx, idxSHA, statusEnv := rc.fetchIndex(ctx, req.ExpectedIndexSHA256, req.StrictIndex)
	if !statusEnv.OK {
		return statusEnv
	}
	cv, err := resolveFromIndex(idx, req.ChartName, req.Version, req.IncludeDevel)
	if err != nil || cv == nil || len(cv.URLs) == 0 {
		return fail("REPOSITORY_NOT_FOUND", "No matching chart version or download URL in repository index.")
	}
	indexDigest := strings.TrimPrefix(strings.ToLower(strings.TrimSpace(cv.Digest)), "sha256:")
	expectedDigest := strings.ToLower(strings.TrimSpace(req.ExpectedChartSHA256))
	if expectedDigest != "" && indexDigest != "" && expectedDigest != indexDigest {
		return fail("DIGEST_MISMATCH", "Caller expectedChartSha256 conflicts with repository index digest.")
	}
	effectivePin := expectedDigest
	if effectivePin == "" {
		effectivePin = indexDigest
	}
	if strings.EqualFold(req.IntegrityPolicy, "REQUIRE_PIN") && effectivePin == "" {
		return fail("DIGEST_MISMATCH", "Integrity policy REQUIRE_PIN requires a SHA-256 digest pin.")
	}

	var lastErr error
	var lastStatus int
	for _, mirror := range cv.URLs {
		targetURL, err := resolveChartDownloadURL(rc.base, mirror)
		if err != nil {
			lastErr = errors.New("POLICY_DENIED")
			continue
		}
		archiveBytes, status, err := rc.get(ctx, targetURL, maxArchiveBytes)
		if err != nil {
			lastErr = err
			lastStatus = status
			if err.Error() == "POLICY_DENIED" {
				return repoErrorEnvelope(err, status)
			}
			continue
		}
		// Intentionally fail-closed on digest mismatch or corrupt archive rather than
		// silently falling back to another mirror after receiving tampered bytes.
		captured, err := readChartArchiveBytes(ctx, archiveBytes, effectivePin)
		if err != nil {
			if errors.Is(err, errDigestMismatch) {
				return fail("DIGEST_MISMATCH", "Downloaded chart archive SHA-256 did not match expected digest.")
			}
			return chartErrorEnvelope(err)
		}
		// Reload via Helm loader from validated archive bytes.
		ch, err := loadChartFromCaptured(captured)
		if err != nil || ch.Name() != cv.Name || ch.Metadata.Version != cv.Version {
			return fail("CHART_INVALID", "Downloaded chart metadata does not match resolved chart name/version.")
		}
		fileName, ok := packageFileName(ch)
		if !ok {
			fileName = cv.Name + "-" + cv.Version + ".tgz"
		}
		res := pullRepoResult{
			IndexSHA256: idxSHA,
			ChartName:   ch.Name(),
			Version:     ch.Metadata.Version,
			Archive: packageResult{
				FileName: fileName,
				Archive:  archiveBytes,
				SHA256:   captured.ArchiveSHA,
			},
		}
		if req.FetchProvenance {
			provURL, uerr := resolveProvenanceURL(targetURL)
			if uerr != nil {
				return fail("INVALID_REQUEST", "Could not derive provenance URL for chart archive.")
			}
			provBytes, pStatus, perr := rc.get(ctx, provURL, ociProvMaxBytes)
			if perr != nil {
				if pStatus == http.StatusNotFound {
					return fail("PROVENANCE_VERIFICATION_FAILED", "Provenance file (.prov) was not found alongside the chart archive.")
				}
				return repoErrorEnvelope(perr, pStatus)
			}
			res.ProvenanceBase64 = provBytes
			res.ProvenanceSHA256 = sha256Hex(provBytes)
		}
		return okEnvelope(res)
	}
	return repoErrorEnvelope(lastErr, lastStatus)
}

type depPullError struct {
	apiErr *apiError
}

func (e *depPullError) Error() string {
	if e == nil || e.apiErr == nil {
		return "dependency pull failed"
	}
	return e.apiErr.Message
}

func pullChartArchiveFromRepo(ctx context.Context, conn repositoryConnectionInput, chartName, versionConstraint string) ([]byte, *v2.Chart, string, error) {
	rawReq, merr := json.Marshal(pullRepoRequest{
		Connection: conn,
		ChartName:  chartName,
		Version:    versionConstraint,
	})
	if merr != nil {
		return nil, nil, "", &depPullError{apiErr: &apiError{Code: "INTERNAL_ERROR", Message: "Could not encode repository dependency request."}}
	}
	env := handlePullRepository(ctx, rawReq)
	if !env.OK {
		if env.Error != nil {
			cp := *env.Error
			return nil, nil, "", &depPullError{apiErr: &cp}
		}
		return nil, nil, "", &depPullError{apiErr: &apiError{Code: "REPOSITORY_UNAVAILABLE", Message: "repository dependency pull failed"}}
	}
	pulled, ok := env.Result.(pullRepoResult)
	if !ok {
		return nil, nil, "", &depPullError{apiErr: &apiError{Code: "INTERNAL_ERROR", Message: "Unexpected repository pull result."}}
	}
	captured, err := readChartArchiveBytes(ctx, pulled.Archive.Archive, pulled.Archive.SHA256)
	if err != nil {
		e := chartErrorEnvelope(err)
		return nil, nil, "", &depPullError{apiErr: e.Error}
	}
	ch, err := loadChartFromCaptured(captured)
	if err != nil {
		e := chartErrorEnvelope(err)
		return nil, nil, "", &depPullError{apiErr: e.Error}
	}
	return pulled.Archive.Archive, ch, pulled.Archive.SHA256, nil
}

// --- generateRepositoryIndex (official helm repo index / merge) ---

type indexChartEntryInput struct {
	Chart    chartInput `json:"chart"`
	FileName string     `json:"fileName,omitempty"`
}

type generateRepoIndexRequest struct {
	Charts                  []indexChartEntryInput `json:"charts"`
	BaseURL                 string                 `json:"baseUrl,omitempty"`
	ExistingIndexYAML       string                 `json:"existingIndexYaml,omitempty"`
	GeneratedAtEpochSeconds *int64                 `json:"generatedAtEpochSeconds,omitempty"`
	Annotations             map[string]string      `json:"annotations,omitempty"`
}

type generateRepoIndexResult struct {
	IndexYAML    string `json:"indexYaml"`
	SHA256       string `json:"sha256"`
	ChartCount   int    `json:"chartCount"`
	VersionCount int    `json:"versionCount"`
}

func handleGenerateRepositoryIndex(ctx context.Context, raw json.RawMessage) envelope {
	var req generateRepoIndexRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid generateRepositoryIndex request.")
	}
	if len(req.Charts) > 512 {
		return fail("INPUT_LIMIT", "generateRepositoryIndex supports at most 512 charts per call.")
	}
	if len(req.ExistingIndexYAML) > repoIndexMaxBytes {
		return fail("INPUT_LIMIT", "existingIndexYaml exceeds 16 MiB limit.")
	}
	if req.BaseURL != "" {
		u, err := url.Parse(strings.TrimSpace(req.BaseURL))
		if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" || u.User != nil {
			return failDetails("INVALID_REQUEST", "baseUrl must be a valid http(s) URL without userinfo.", map[string]string{"field": "baseUrl"})
		}
	}
	if req.GeneratedAtEpochSeconds != nil && (*req.GeneratedAtEpochSeconds < 0 || *req.GeneratedAtEpochSeconds > maxSourceDateEpoch) {
		return failDetails("INVALID_REQUEST", "generatedAtEpochSeconds out of valid UTC range.", map[string]string{"field": "generatedAtEpochSeconds"})
	}

	idx := repo.NewIndexFile()
	for _, entry := range req.Charts {
		captured, err := loadHelmChart(ctx, entry.Chart)
		if err != nil {
			return chartErrorEnvelope(err)
		}
		if len(captured.ArchiveRaw) == 0 {
			return fail("INVALID_REQUEST", "Each chart in generateRepositoryIndex must be a .tgz archive (ARCHIVE_PATH or ARCHIVE_BYTES).")
		}
		fn := strings.TrimSpace(entry.FileName)
		if fn == "" {
			var ok bool
			fn, ok = packageFileName(captured.Chart)
			if !ok {
				fn = captured.Chart.Name() + "-" + captured.Chart.Metadata.Version + ".tgz"
			}
		} else if !portableName(fn) || len(fn) > maxPackageName {
			return failDetails("INVALID_REQUEST", "Invalid chart archive fileName.", map[string]string{"field": "fileName"})
		}
		if err := idx.MustAdd(captured.Chart.Metadata, fn, strings.TrimSpace(req.BaseURL), captured.ArchiveSHA); err != nil {
			return fail("CHART_INVALID", "Failed to add chart metadata to repository index.")
		}
	}

	if strings.TrimSpace(req.ExistingIndexYAML) != "" {
		var existing repo.IndexFile
		if err := yaml.Unmarshal([]byte(req.ExistingIndexYAML), &existing); err != nil {
			return fail("INDEX_INVALID", "Could not parse existingIndexYaml.")
		}
		idx.Merge(&existing)
	}
	if len(req.Annotations) > 0 {
		if idx.Annotations == nil {
			idx.Annotations = map[string]string{}
		}
		for k, v := range req.Annotations {
			idx.Annotations[k] = v
		}
	}
	if req.GeneratedAtEpochSeconds != nil {
		idx.Generated = time.Unix(*req.GeneratedAtEpochSeconds, 0).UTC()
	}
	idx.SortEntries()

	outBytes, err := yaml.Marshal(idx)
	if err != nil {
		return fail("INTERNAL_ERROR", "Could not serialize generated repository index.yaml.")
	}
	if len(outBytes) > repoIndexMaxBytes {
		return fail("OUTPUT_LIMIT", "Generated index.yaml exceeds 16 MiB limit.")
	}
	verCount := 0
	for _, vers := range idx.Entries {
		verCount += len(vers)
	}
	return okEnvelope(generateRepoIndexResult{
		IndexYAML:    string(outBytes),
		SHA256:       sha256Hex(outBytes),
		ChartCount:   len(idx.Entries),
		VersionCount: verCount,
	})
}

func loadChartFromCaptured(captured *capturedChart) (*v2.Chart, error) {
	buffered := make([]*archive.BufferedFile, 0, len(captured.Files))
	for _, f := range captured.Files {
		data := f.Data
		if isTextChartPath(f.Name) {
			data = bytes.TrimPrefix(data, []byte{0xEF, 0xBB, 0xBF})
		}
		buffered = append(buffered, &archive.BufferedFile{
			Name:    f.Name,
			Data:    data,
			ModTime: f.ModTime,
		})
	}
	return loader.LoadFiles(buffered)
}
