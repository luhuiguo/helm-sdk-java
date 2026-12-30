// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"slices"
	"strings"
	"sync/atomic"
	"time"

	"github.com/Masterminds/semver/v3"
	"github.com/opencontainers/go-digest"
	spec "github.com/opencontainers/image-spec/specs-go/v1"
	v2 "helm.sh/helm/v4/pkg/chart/v2"
	"helm.sh/helm/v4/pkg/registry"
	"oras.land/oras-go/v2/content"
	"oras.land/oras-go/v2/errdef"
	"oras.land/oras-go/v2/registry/remote"
	"oras.land/oras-go/v2/registry/remote/auth"
)

const (
	ociMetadataMaxBytes        = 4 << 20
	ociProvMaxBytes            = 1 << 20
	ociMaxRedirects            = 5
	defaultOCITimeoutMs        = 60_000
	maxOCITimeoutMs            = 120_000
	dockerSchema2Media         = "application/vnd.docker.distribution.manifest.v2+json"
	ociMaxAnnotationCount      = 64
	ociMaxAnnotationKeyBytes   = 256
	ociMaxAnnotationValueBytes = 4096
	ociMaxAnnotationTotalBytes = 32 << 10
	ociMaxReferrersLimit       = 1024
)

var ociTagPattern = regexp.MustCompile(`^[A-Za-z0-9_][A-Za-z0-9._-]{0,127}$`)

type ociConnectionInput struct {
	RegistryURL        string        `json:"registryUrl"`
	Repository         string        `json:"repository"`
	Auth               repoAuthInput `json:"auth,omitempty"`
	CACertificatePEM   string        `json:"caCertificatePem,omitempty"`
	ClientCertPEM      string        `json:"clientCertificatePem,omitempty"`
	ClientKeyPEM       string        `json:"clientKeyPem,omitempty"`
	InsecureSkipVerify bool          `json:"insecureSkipVerify,omitempty"`
	AuthRealm          string        `json:"authRealm,omitempty"`
	AllowInsecureHTTP  bool          `json:"allowInsecureHttp,omitempty"`
	AllowBlobRedirects *bool         `json:"allowBlobRedirects,omitempty"`
	AllowedBlobOrigins []string      `json:"allowedBlobOrigins,omitempty"`
	ProxyURL           string        `json:"proxyUrl,omitempty"`
	TimeoutMillis      int           `json:"timeoutMillis,omitempty"`
}

type ociSession struct {
	repo           *remote.Repository
	transport      *http.Transport
	crossOriginTr  *http.Transport
	guard          *ociRoundTripper
	timeout        time.Duration
	lastHTTPStatus atomic.Int32
	writes         atomic.Bool
}

type ociRoundTripper struct {
	base               http.RoundTripper
	crossOriginBase    http.RoundTripper
	registryOrigin     string
	authRealmOrigin    string
	allowBlobRedirects bool
	allowedBlobOrigins map[string]bool
	session            *ociSession
}

func newOCISession(conn ociConnectionInput, isWrite bool) (*ociSession, error) {
	u, err := url.Parse(strings.TrimSpace(conn.RegistryURL))
	if err != nil || u.Host == "" || u.User != nil || u.RawQuery != "" || u.Fragment != "" {
		return nil, errors.New("invalid OCI registryUrl")
	}
	scheme := strings.ToLower(u.Scheme)
	if scheme != "https" && !(scheme == "http" && conn.AllowInsecureHTTP) {
		return nil, errors.New("OCI registryUrl must use https unless allowInsecureHttp=true")
	}
	repoPath := strings.Trim(strings.TrimSpace(conn.Repository), "/")
	if repoPath == "" {
		return nil, errors.New("OCI repository is required")
	}
	timeoutMs := conn.TimeoutMillis
	if timeoutMs == 0 {
		timeoutMs = defaultOCITimeoutMs
	}
	if timeoutMs < 1 || timeoutMs > maxOCITimeoutMs {
		return nil, errors.New("OCI timeout must be 1..120000 ms")
	}
	timeout := time.Duration(timeoutMs) * time.Millisecond

	tlsCfg := &tls.Config{
		MinVersion:         tls.VersionTLS12,
		InsecureSkipVerify: conn.InsecureSkipVerify, //nolint:gosec // explicit opt-in by caller
	}
	if !conn.InsecureSkipVerify && conn.CACertificatePEM != "" {
		pool, err := parseExplicitCertPool(conn.CACertificatePEM)
		if err != nil {
			return nil, errors.New("invalid OCI caCertificatePem")
		}
		tlsCfg.RootCAs = pool
	}
	if conn.ClientCertPEM != "" || conn.ClientKeyPEM != "" {
		if conn.ClientCertPEM == "" || conn.ClientKeyPEM == "" {
			return nil, errors.New("both clientCertificatePem and clientKeyPem are required for OCI mTLS")
		}
		cert, err := tls.X509KeyPair([]byte(conn.ClientCertPEM), []byte(conn.ClientKeyPEM))
		if err != nil {
			return nil, errors.New("invalid OCI mTLS client certificate or key")
		}
		tlsCfg.Certificates = []tls.Certificate{cert}
	}
	var proxyFunc func(*http.Request) (*url.URL, error)
	if conn.ProxyURL != "" {
		pu, err := url.Parse(conn.ProxyURL)
		if err != nil || (pu.Scheme != "http" && pu.Scheme != "https") || pu.Host == "" {
			return nil, errors.New("invalid OCI proxyUrl")
		}
		proxyFunc = http.ProxyURL(pu)
	}

	realmOrigin := ""
	if conn.AuthRealm != "" {
		// Allow GCR/Google Artifact Registry realms like https://gcr.io/v2/token!
		ru, err := url.Parse(strings.TrimSpace(conn.AuthRealm))
		if err != nil || ru.Host == "" || !strings.EqualFold(ru.Scheme, "https") {
			return nil, errors.New("invalid OCI authRealm (must be https)")
		}
		realmOrigin = canonicalOrigin(ru)
	}

	allowRedirects := true
	if conn.AllowBlobRedirects != nil {
		allowRedirects = *conn.AllowBlobRedirects
	}
	allowedBlobs := map[string]bool{}
	for _, raw := range conn.AllowedBlobOrigins {
		bu, err := url.Parse(strings.TrimSpace(raw))
		if err != nil || bu.Host == "" || !strings.EqualFold(bu.Scheme, "https") {
			return nil, errors.New("invalid allowedBlobOrigins entry")
		}
		allowedBlobs[canonicalOrigin(bu)] = true
	}

	tr := &http.Transport{
		Proxy:                  proxyFunc,
		DialContext:            (&net.Dialer{Timeout: min(timeout, 30*time.Second), KeepAlive: 30 * time.Second}).DialContext,
		ForceAttemptHTTP2:      !isWrite,
		TLSClientConfig:        tlsCfg,
		TLSHandshakeTimeout:    min(timeout, 15*time.Second),
		ResponseHeaderTimeout:  timeout,
		MaxIdleConns:           8,
		MaxIdleConnsPerHost:    8,
		MaxResponseHeaderBytes: 64 << 10,
	}
	// Separate transport without client certificates so cross-origin blob
	// redirects and cross-origin token realms never receive OCI mTLS client identity.
	crossTLS := tlsCfg.Clone()
	crossTLS.Certificates = nil
	crossTLS.GetClientCertificate = nil
	crossTr := &http.Transport{
		Proxy:                  proxyFunc,
		DialContext:            (&net.Dialer{Timeout: min(timeout, 30*time.Second), KeepAlive: 30 * time.Second}).DialContext,
		ForceAttemptHTTP2:      !isWrite,
		TLSClientConfig:        crossTLS,
		TLSHandshakeTimeout:    min(timeout, 15*time.Second),
		ResponseHeaderTimeout:  timeout,
		MaxIdleConns:           8,
		MaxIdleConnsPerHost:    8,
		MaxResponseHeaderBytes: 64 << 10,
	}
	if isWrite {
		tr.DisableKeepAlives = true
		crossTr.DisableKeepAlives = true
	}

	session := &ociSession{transport: tr, crossOriginTr: crossTr, timeout: timeout}
	guard := &ociRoundTripper{
		base:               tr,
		crossOriginBase:    crossTr,
		registryOrigin:     canonicalOrigin(u),
		authRealmOrigin:    realmOrigin,
		allowBlobRedirects: allowRedirects,
		allowedBlobOrigins: allowedBlobs,
		session:            session,
	}
	session.guard = guard

	httpClient := &http.Client{
		Timeout:   timeout,
		Transport: guard,
		CheckRedirect: func(*http.Request, []*http.Request) error {
			return http.ErrUseLastResponse // managed safely inside ociRoundTripper
		},
	}

	// Build isolated ORAS repository with ZERO ambient Docker/Helm credential store fallback.
	r, err := remote.NewRepository(u.Host + "/" + repoPath)
	if err != nil {
		tr.CloseIdleConnections()
		return nil, errors.New("invalid OCI repository reference")
	}
	creds := auth.Credential{}
	switch strings.ToUpper(conn.Auth.Type) {
	case "BASIC":
		creds.Username = conn.Auth.Username
		creds.Password = conn.Auth.Password
	case "BEARER":
		creds.AccessToken = conn.Auth.Token
	}
	authClient := &auth.Client{
		Client: httpClient,
		Cache:  auth.NewCache(),
		Header: http.Header{"User-Agent": []string{"helm-sdk-java"}},
		Credential: func(_ context.Context, registryHost string) (auth.Credential, error) {
			if !strings.EqualFold(registryHost, r.Reference.Registry) {
				return auth.EmptyCredential, nil
			}
			return creds, nil
		},
	}
	r.Client = authClient
	r.PlainHTTP = scheme == "http"
	r.ManifestMediaTypes = []string{spec.MediaTypeImageManifest, dockerSchema2Media}
	r.TagListPageSize = 100
	r.TagListMaxPages = 64
	r.ReferrerListMaxPages = 64
	r.MaxMetadataBytes = ociMetadataMaxBytes
	r.SkipReferrersGC = true
	session.repo = r
	return session, nil
}

func (s *ociSession) close() {
	s.transport.CloseIdleConnections()
	if s.crossOriginTr != nil {
		s.crossOriginTr.CloseIdleConnections()
	}
}

func (g *ociRoundTripper) RoundTrip(req *http.Request) (*http.Response, error) {
	if err := req.Context().Err(); err != nil {
		return nil, err
	}
	// Do NOT mark writes=true on an unauthenticated empty POST /blobs/uploads/ challenge:
	// public-read / private-write registries (Docker Hub, GHCR, Harbor) legitimately return
	// 401 on the first POST to issue a push Bearer token challenge without persisting anything.
	isMutating := req.Method == http.MethodPost || req.Method == http.MethodPut || req.Method == http.MethodPatch || req.Method == http.MethodDelete
	hasAuth := req.Header.Get("Authorization") != ""
	if isMutating && hasAuth {
		g.session.writes.Store(true)
	}

	currentReq := req
	for hop := 0; hop <= ociMaxRedirects; hop++ {
		origin := canonicalOrigin(currentReq.URL)
		if g.authRealmOrigin != "" && hop == 0 {
			if origin != g.registryOrigin && origin != g.authRealmOrigin {
				return nil, errors.New("REGISTRY_POLICY_DENIED")
			}
		}
		rt := g.crossOriginBase
		if origin == g.registryOrigin || rt == nil {
			rt = g.base
		}
		resp, err := rt.RoundTrip(currentReq)
		if err != nil {
			return nil, err
		}
		g.session.lastHTTPStatus.Store(int32(resp.StatusCode))

		// If an unauthenticated mutating request actually got accepted (2xx/3xx, not 401),
		// mark writes=true so indeterminate tracking remains exact.
		if isMutating && !hasAuth && resp.StatusCode != http.StatusUnauthorized && resp.StatusCode != http.StatusForbidden {
			g.session.writes.Store(true)
		}

		// Handle standard OCI 302/307 CDN/S3/GCS blob redirects on GET/HEAD without leaking Authorization!
		if (currentReq.Method == http.MethodGet || currentReq.Method == http.MethodHead) &&
			resp.StatusCode >= 300 && resp.StatusCode < 400 {
			loc := resp.Header.Get("Location")
			_ = resp.Body.Close()
			if !g.allowBlobRedirects || loc == "" || hop == ociMaxRedirects {
				return nil, errors.New("REGISTRY_POLICY_DENIED")
			}
			nextU, err := currentReq.URL.Parse(loc)
			if err != nil {
				return nil, errors.New("REGISTRY_POLICY_DENIED")
			}
			if strings.EqualFold(currentReq.URL.Scheme, "https") && !strings.EqualFold(nextU.Scheme, "https") {
				return nil, errors.New("REGISTRY_POLICY_DENIED")
			}
			nextOrigin := canonicalOrigin(nextU)
			if len(g.allowedBlobOrigins) > 0 && nextOrigin != g.registryOrigin && !g.allowedBlobOrigins[nextOrigin] {
				return nil, errors.New("REGISTRY_POLICY_DENIED")
			}
			nextReq := currentReq.Clone(currentReq.Context())
			nextReq.URL = nextU
			nextReq.Host = nextU.Host
			// NEVER forward registry Authorization header to redirected blob CDN/storage origins!
			if nextOrigin != g.registryOrigin {
				nextReq.Header.Del("Authorization")
			}
			currentReq = nextReq
			continue
		}
		return resp, nil
	}
	return nil, errors.New("REGISTRY_POLICY_DENIED")
}

func ociErrorEnvelope(s *ociSession, err error, isMutation bool) envelope {
	status := 0
	attempted := false
	if s != nil {
		status = int(s.lastHTTPStatus.Load())
		attempted = s.writes.Load()
	}
	code := "REGISTRY_UNAVAILABLE"
	msg := "OCI registry request failed."
	switch {
	case errors.Is(err, context.Canceled):
		code = "CANCELLED"
		msg = "OCI operation was cancelled."
	case errors.Is(err, context.DeadlineExceeded):
		code = "TIMEOUT"
		msg = "OCI operation timed out."
	case status == http.StatusUnauthorized || status == http.StatusForbidden || (err != nil && strings.Contains(strings.ToLower(err.Error()), "unauthorized")):
		code = "REGISTRY_UNAUTHORIZED"
		msg = "OCI registry rejected credentials."
	case status == http.StatusNotFound || (err != nil && strings.Contains(strings.ToLower(err.Error()), "not found")):
		code = "REGISTRY_NOT_FOUND"
		msg = "OCI chart tag or manifest was not found."
	case err != nil && strings.Contains(err.Error(), "REGISTRY_POLICY_DENIED"):
		code = "REGISTRY_POLICY_DENIED"
		msg = "OCI request or redirect violated registry connection policy."
	case err != nil && strings.Contains(strings.ToLower(err.Error()), "missing username or password"):
		code = "REGISTRY_UNAUTHORIZED"
		msg = "OCI registry requires Basic authentication credentials."
	}
	if isMutation {
		return failMutation(code, msg, attempted, status, "", nil)
	}
	return envelope{Error: &apiError{Code: code, Message: msg, HTTPStatus: status}}
}

// --- listOciTags ---

type listOCITagsRequest struct {
	Connection ociConnectionInput `json:"connection"`
	Limit      int                `json:"limit,omitempty"`
}

type listOCITagsResult struct {
	Tags []string `json:"tags"`
}

func handleListOCITags(ctx context.Context, raw json.RawMessage) envelope {
	var req listOCITagsRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid listOciTags request.")
	}
	if req.Limit < 0 || req.Limit > 6400 {
		return failDetails("INVALID_REQUEST", "listOciTags limit must be 0..6400.", map[string]string{"field": "limit"})
	}
	s, err := newOCISession(req.Connection, false)
	if err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	defer s.close()

	tctx, cancel := context.WithTimeout(ctx, s.timeout)
	defer cancel()
	limit := req.Limit
	if limit == 0 {
		limit = 6400
	}
	var tags []string
	err = s.repo.Tags(tctx, "", func(page []string) error {
		for _, t := range page {
			tags = append(tags, t)
			if len(tags) >= limit {
				return errors.New("STOP_LIMIT")
			}
		}
		return nil
	})
	if err != nil && err.Error() != "STOP_LIMIT" {
		return ociErrorEnvelope(s, err, false)
	}
	if tags == nil {
		tags = []string{}
	}
	return okEnvelope(listOCITagsResult{Tags: tags})
}

// --- resolveOciChart & pullOciChart ---

type ociSelectorInput struct {
	Kind  string `json:"kind"` // TAG | VERSION_CONSTRAINT | DIGEST
	Value string `json:"value"`
}

type ociResolveRequest struct {
	Connection          ociConnectionInput `json:"connection"`
	Selector            ociSelectorInput   `json:"selector"`
	ExpectedManifestSHA string             `json:"expectedManifestSha256,omitempty"`
	ExpectedArchiveSHA  string             `json:"expectedArchiveSha256,omitempty"`
	IncludeDevel        bool               `json:"includeDevel,omitempty"`
}

type ociChartDescriptorDTO struct {
	Reference           string            `json:"reference"`
	ManifestDigest      string            `json:"manifestDigest"`
	ConfigDigest        string            `json:"configDigest"`
	ArchiveDigest       string            `json:"archiveDigest"`
	ArchiveSHA256       string            `json:"archiveSha256"`
	ArchiveSize         int64             `json:"archiveSize"`
	ChartName           string            `json:"chartName"`
	ChartVersion        string            `json:"chartVersion"`
	AppVersion          string            `json:"appVersion,omitempty"`
	Description         string            `json:"description,omitempty"`
	ProvenanceAvailable bool              `json:"provenanceAvailable"`
	ProvenanceDigest    string            `json:"provenanceDigest,omitempty"`
	Annotations         map[string]string `json:"annotations,omitempty"`
}

type resolvedOCIArtifact struct {
	Descriptor ociChartDescriptorDTO
	ChartLayer spec.Descriptor
	ProvLayer  *spec.Descriptor
	Metadata   v2.Metadata
}

func (s *ociSession) resolveArtifact(ctx context.Context, req ociResolveRequest) (*resolvedOCIArtifact, envelope) {
	var ref string
	switch strings.ToUpper(req.Selector.Kind) {
	case "TAG":
		ref = strings.TrimSpace(req.Selector.Value)
		if ref == "" {
			return nil, fail("INVALID_REQUEST", "OCI tag selector cannot be empty.")
		}
	case "DIGEST":
		ref = strings.TrimSpace(req.Selector.Value)
		if !strings.HasPrefix(ref, "sha256:") || !sha256Pattern.MatchString(strings.TrimPrefix(ref, "sha256:")) {
			return nil, fail("INVALID_REQUEST", "OCI digest selector must be sha256:<64-hex>.")
		}
	case "VERSION_CONSTRAINT":
		constraint, err := semver.NewConstraint(strings.TrimSpace(req.Selector.Value))
		if err != nil {
			return nil, fail("INVALID_REQUEST", "Invalid semver version constraint.")
		}
		var bestTag string
		var bestVer *semver.Version
		err = s.repo.Tags(ctx, "", func(page []string) error {
			for _, tag := range page {
				// Helm maps '+' in semver to '_' in OCI tags.
				cand := strings.ReplaceAll(tag, "_", "+")
				sv, err := semver.NewVersion(cand)
				if err != nil {
					continue
				}
				if !req.IncludeDevel && sv.Prerelease() != "" {
					continue
				}
				if constraint.Check(sv) && (bestVer == nil || sv.GreaterThan(bestVer)) {
					bestVer = sv
					bestTag = tag
				}
			}
			return nil
		})
		if err != nil {
			return nil, ociErrorEnvelope(s, err, false)
		}
		if bestTag == "" {
			return nil, fail("REGISTRY_NOT_FOUND", "No OCI tag matched version constraint.")
		}
		ref = bestTag
	default:
		return nil, fail("INVALID_REQUEST", "Unsupported OCI selector kind.")
	}

	desc, rc, err := s.repo.FetchReference(ctx, ref)
	if err != nil {
		return nil, ociErrorEnvelope(s, err, false)
	}
	if desc.Size > ociMetadataMaxBytes {
		_ = rc.Close()
		return nil, fail("INPUT_LIMIT", "OCI manifest exceeds 4 MiB limit.")
	}
	manifestBytes, err := io.ReadAll(io.LimitReader(rc, ociMetadataMaxBytes+1))
	_ = rc.Close()
	if err != nil {
		return nil, ociErrorEnvelope(s, err, false)
	}
	if int64(len(manifestBytes)) > ociMetadataMaxBytes {
		return nil, fail("INPUT_LIMIT", "OCI manifest exceeds 4 MiB limit.")
	}
	if desc.Size >= 0 && int64(len(manifestBytes)) != desc.Size {
		return nil, ociErrorEnvelope(s, errors.New("OCI manifest size mismatch"), false)
	}
	manifestSHA := sha256Hex(manifestBytes)
	if desc.Digest != "" && desc.Digest.String() != "sha256:"+manifestSHA {
		return nil, fail("DIGEST_MISMATCH", "OCI manifest digest mismatch.")
	}
	if req.ExpectedManifestSHA != "" && manifestSHA != req.ExpectedManifestSHA {
		return nil, fail("DIGEST_MISMATCH", "OCI manifest digest did not match expectedManifestSha256.")
	}
	var manifest spec.Manifest
	if err := json.Unmarshal(manifestBytes, &manifest); err != nil {
		return nil, fail("MANIFEST_INVALID", "OCI manifest JSON is invalid.")
	}
	if manifest.Config.MediaType != registry.ConfigMediaType {
		return nil, fail("MANIFEST_INVALID", "OCI artifact is not a Helm chart (unexpected config mediaType).")
	}
	if manifest.Config.Size > ociMetadataMaxBytes {
		return nil, fail("INPUT_LIMIT", "OCI config metadata exceeds 4 MiB limit.")
	}
	cfgRC, err := s.repo.Fetch(ctx, manifest.Config)
	if err != nil {
		return nil, ociErrorEnvelope(s, err, false)
	}
	cfgBytes, err := io.ReadAll(io.LimitReader(cfgRC, ociMetadataMaxBytes+1))
	_ = cfgRC.Close()
	if err != nil {
		return nil, ociErrorEnvelope(s, err, false)
	}
	if int64(len(cfgBytes)) > ociMetadataMaxBytes {
		return nil, fail("INPUT_LIMIT", "OCI config metadata exceeds 4 MiB limit.")
	}
	if manifest.Config.Size >= 0 && int64(len(cfgBytes)) != manifest.Config.Size {
		return nil, ociErrorEnvelope(s, errors.New("OCI config size mismatch"), false)
	}
	if manifest.Config.Digest != "" && manifest.Config.Digest.String() != "sha256:"+sha256Hex(cfgBytes) {
		return nil, fail("DIGEST_MISMATCH", "OCI config digest mismatch.")
	}
	var meta v2.Metadata
	if err := json.Unmarshal(cfgBytes, &meta); err != nil || meta.Name == "" || meta.Version == "" {
		return nil, fail("MANIFEST_INVALID", "OCI Helm chart config metadata is invalid.")
	}

	var chartLayer *spec.Descriptor
	var provLayer *spec.Descriptor
	for i := range manifest.Layers {
		l := manifest.Layers[i]
		switch l.MediaType {
		case registry.ChartLayerMediaType, registry.LegacyChartLayerMediaType:
			if chartLayer != nil {
				return nil, fail("MANIFEST_INVALID", "OCI manifest contains multiple Helm chart layers.")
			}
			cp := l
			chartLayer = &cp
		case registry.ProvLayerMediaType:
			if provLayer != nil {
				return nil, fail("MANIFEST_INVALID", "OCI manifest contains multiple Helm provenance layers.")
			}
			cp := l
			provLayer = &cp
		}
	}
	if chartLayer == nil {
		return nil, fail("MANIFEST_INVALID", "OCI manifest does not contain a Helm chart layer.")
	}
	archiveSHA := strings.TrimPrefix(chartLayer.Digest.String(), "sha256:")
	if req.ExpectedArchiveSHA != "" && archiveSHA != req.ExpectedArchiveSHA {
		return nil, fail("DIGEST_MISMATCH", "OCI chart layer digest did not match expectedArchiveSha256.")
	}
	out := &resolvedOCIArtifact{
		ChartLayer: *chartLayer,
		ProvLayer:  provLayer,
		Metadata:   meta,
		Descriptor: ociChartDescriptorDTO{
			Reference:           ref,
			ManifestDigest:      "sha256:" + manifestSHA,
			ConfigDigest:        manifest.Config.Digest.String(),
			ArchiveDigest:       chartLayer.Digest.String(),
			ArchiveSHA256:       archiveSHA,
			ArchiveSize:         chartLayer.Size,
			ChartName:           meta.Name,
			ChartVersion:        meta.Version,
			AppVersion:          meta.AppVersion,
			Description:         meta.Description,
			ProvenanceAvailable: provLayer != nil,
			Annotations:         cloneStringMap(manifest.Annotations),
		},
	}
	if provLayer != nil {
		out.Descriptor.ProvenanceDigest = provLayer.Digest.String()
	}
	return out, envelope{OK: true}
}

func handleResolveOCI(ctx context.Context, raw json.RawMessage) envelope {
	var req ociResolveRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid resolveOciChart request.")
	}
	s, err := newOCISession(req.Connection, false)
	if err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	defer s.close()
	tctx, cancel := context.WithTimeout(ctx, s.timeout)
	defer cancel()

	resolved, statusEnv := s.resolveArtifact(tctx, req)
	if !statusEnv.OK {
		return statusEnv
	}
	return okEnvelope(resolved.Descriptor)
}

type pullOCIResult struct {
	Descriptor       ociChartDescriptorDTO `json:"descriptor"`
	Archive          packageResult         `json:"archive"`
	ProvenanceBase64 []byte                `json:"provenanceBase64,omitempty"`
	ProvenanceSHA256 string                `json:"provenanceSha256,omitempty"`
}

func handlePullOCI(ctx context.Context, raw json.RawMessage) envelope {
	var req ociResolveRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid pullOciChart request.")
	}
	s, err := newOCISession(req.Connection, false)
	if err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	defer s.close()
	tctx, cancel := context.WithTimeout(ctx, s.timeout)
	defer cancel()

	resolved, statusEnv := s.resolveArtifact(tctx, req)
	if !statusEnv.OK {
		return statusEnv
	}
	if resolved.ChartLayer.Size > maxArchiveBytes {
		return fail("INPUT_LIMIT", "OCI chart layer exceeds 8 MiB limit.")
	}
	rc, err := s.repo.Fetch(tctx, resolved.ChartLayer)
	if err != nil {
		return ociErrorEnvelope(s, err, false)
	}
	archiveBytes, err := content.ReadAll(rc, resolved.ChartLayer)
	_ = rc.Close()
	if err != nil {
		return ociErrorEnvelope(s, err, false)
	}
	captured, err := readChartArchiveBytes(tctx, archiveBytes, resolved.Descriptor.ArchiveSHA256)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	ch, err := loadChartFromCaptured(captured)
	if err != nil || ch.Name() != resolved.Metadata.Name || ch.Metadata.Version != resolved.Metadata.Version {
		return fail("CHART_INVALID", "Pulled OCI chart archive does not match manifest metadata.")
	}
	fileName, ok := packageFileName(ch)
	if !ok {
		fileName = ch.Name() + "-" + ch.Metadata.Version + ".tgz"
	}

	out := pullOCIResult{
		Descriptor: resolved.Descriptor,
		Archive: packageResult{
			FileName: fileName,
			Archive:  archiveBytes,
			SHA256:   captured.ArchiveSHA,
		},
	}
	// Fetch provenance layer consistently whenever manifest advertises one; reject oversized/invalid layers.
	if resolved.ProvLayer != nil {
		if resolved.ProvLayer.Size > ociProvMaxBytes {
			return fail("INPUT_LIMIT", "OCI provenance layer exceeds 1 MiB limit.")
		}
		if resolved.ProvLayer.Size <= 0 {
			return fail("MANIFEST_INVALID", "OCI provenance layer has invalid size.")
		}
		prc, err := s.repo.Fetch(tctx, *resolved.ProvLayer)
		if err != nil {
			return ociErrorEnvelope(s, err, false)
		}
		provBytes, err := content.ReadAll(prc, *resolved.ProvLayer)
		_ = prc.Close()
		if err != nil {
			return ociErrorEnvelope(s, err, false)
		}
		out.ProvenanceBase64 = provBytes
		out.ProvenanceSHA256 = sha256Hex(provBytes)
	}
	return okEnvelope(out)
}

// --- pushOciChart ---

type pushOCIRequest struct {
	Connection        ociConnectionInput `json:"connection"`
	Chart             chartInput         `json:"chart"`
	Tag               string             `json:"tag,omitempty"`
	AllowTagOverwrite bool               `json:"allowTagOverwrite,omitempty"`
	ProvenanceBase64  string             `json:"provenanceBase64,omitempty"`
	Annotations       map[string]string  `json:"annotations,omitempty"`
	CreationTime      string             `json:"creationTime,omitempty"`
}

func validateOCIAnnotations(anns map[string]string) error {
	if len(anns) == 0 {
		return nil
	}
	if len(anns) > ociMaxAnnotationCount {
		return errors.New("OCI manifest annotations exceed maximum count of 64")
	}
	total := 0
	for k, v := range anns {
		if len(k) == 0 || len(k) > ociMaxAnnotationKeyBytes || strings.TrimSpace(k) != k {
			return errors.New("OCI manifest annotation key must be non-empty, trimmed, and <= 256 bytes")
		}
		for _, r := range k {
			if r < 0x20 || r == 0x7f {
				return errors.New("OCI manifest annotation key contains disallowed control characters")
			}
		}
		if len(v) > ociMaxAnnotationValueBytes || strings.IndexByte(v, 0) >= 0 {
			return errors.New("OCI manifest annotation value exceeds 4096 bytes or contains NUL")
		}
		total += len(k) + len(v)
		if total > ociMaxAnnotationTotalBytes {
			return errors.New("OCI manifest annotations exceed 32 KiB total byte limit")
		}
	}
	return nil
}

// buildHelmOCIAnnotations follows official Helm v4 pkg/registry/chart.go derivation
// (Chart.yaml metadata -> org.opencontainers.image.* + Chart.yaml.annotations), then
// overlays explicit request annotations while rejecting attempts to spoof immutable
// org.opencontainers.image.title or org.opencontainers.image.version keys.
func buildHelmOCIAnnotations(meta *v2.Metadata, creationTime string, custom map[string]string) (map[string]string, error) {
	if err := validateOCIAnnotations(custom); err != nil {
		return nil, err
	}
	if titleOverride, ok := custom[spec.AnnotationTitle]; ok && titleOverride != meta.Name {
		return nil, errors.New("cannot override immutable OCI annotation org.opencontainers.image.title")
	}
	if verOverride, ok := custom[spec.AnnotationVersion]; ok && verOverride != meta.Version {
		return nil, errors.New("cannot override immutable OCI annotation org.opencontainers.image.version")
	}
	created := strings.TrimSpace(creationTime)
	if created != "" {
		parsed, err := time.Parse(time.RFC3339, created)
		if err != nil {
			return nil, errors.New("creationTime must be a valid RFC3339 timestamp")
		}
		created = parsed.UTC().Format(time.RFC3339)
	} else {
		created = time.Now().UTC().Format(time.RFC3339)
	}

	out := map[string]string{}
	addNonBlank := func(k, v string) {
		if strings.TrimSpace(v) != "" {
			out[k] = v
		}
	}
	addNonBlank(spec.AnnotationDescription, meta.Description)
	addNonBlank(spec.AnnotationTitle, meta.Name)
	addNonBlank(spec.AnnotationVersion, meta.Version)
	addNonBlank(spec.AnnotationURL, meta.Home)
	addNonBlank(spec.AnnotationCreated, created)
	if len(meta.Sources) > 0 {
		addNonBlank(spec.AnnotationSource, meta.Sources[0])
	}
	if len(meta.Maintainers) > 0 {
		var sb strings.Builder
		for _, m := range meta.Maintainers {
			if m == nil {
				continue
			}
			if sb.Len() > 0 && (m.Name != "" || m.Email != "") {
				sb.WriteString(", ")
			}
			if m.Name != "" {
				sb.WriteString(m.Name)
			}
			if m.Email != "" {
				sb.WriteString(" (")
				sb.WriteString(m.Email)
				sb.WriteString(")")
			}
		}
		addNonBlank(spec.AnnotationAuthors, sb.String())
	}
	for k, v := range meta.Annotations {
		if k == spec.AnnotationTitle || k == spec.AnnotationVersion {
			continue
		}
		out[k] = v
	}
	for k, v := range custom {
		if k == spec.AnnotationTitle || k == spec.AnnotationVersion {
			continue
		}
		out[k] = v
	}
	if err := validateOCIAnnotations(out); err != nil {
		return nil, err
	}
	return out, nil
}

type pushOCIResult struct {
	Outcome          string `json:"outcome"` // PUBLISHED
	Tag              string `json:"tag"`
	ManifestDigest   string `json:"manifestDigest"`
	ChartSHA256      string `json:"chartSha256"`
	ProvenancePushed bool   `json:"provenancePushed"`
	ProvenanceSHA256 string `json:"provenanceSha256,omitempty"`
}

func handlePushOCI(ctx context.Context, raw json.RawMessage) envelope {
	var req pushOCIRequest
	if err := strictDecode(raw, &req); err != nil {
		return failMutation("INVALID_REQUEST", "Invalid pushOciChart request.", false, 0, "", nil)
	}
	captured, err := loadHelmChart(ctx, req.Chart)
	if err != nil {
		e := chartErrorEnvelope(err)
		return failMutation(e.Error.Code, e.Error.Message, false, 0, "", e.Error.Details)
	}
	if len(captured.ArchiveRaw) == 0 {
		return failMutation("INVALID_REQUEST", "pushOciChart requires an archive chart source (ARCHIVE_PATH or ARCHIVE_BYTES).", false, 0, "", nil)
	}
	var provBytes []byte
	if req.ProvenanceBase64 != "" {
		provBytes, err = decodeStrictBase64(req.ProvenanceBase64, ociProvMaxBytes)
		if err != nil {
			return failMutation("INVALID_REQUEST", "Invalid provenanceBase64 payload.", false, 0, "", nil)
		}
	}
	ociAnnotations, err := buildHelmOCIAnnotations(captured.Chart.Metadata, req.CreationTime, req.Annotations)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "annotations"})
	}
	tag := strings.TrimSpace(req.Tag)
	if tag == "" {
		// Helm maps '+' in semver to '_' for OCI tags.
		tag = strings.ReplaceAll(captured.Chart.Metadata.Version, "+", "_")
	}
	if !ociTagPattern.MatchString(tag) {
		return failMutation("INVALID_REQUEST", "Invalid OCI tag format.", false, 0, "", map[string]string{"field": "tag"})
	}

	s, err := newOCISession(req.Connection, true)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", nil)
	}
	defer s.close()
	tctx, cancel := context.WithTimeout(ctx, s.timeout)
	defer cancel()

	// Respect allowTagOverwrite=false cleanly by checking whether tag already exists pre-write!
	if !req.AllowTagOverwrite {
		if _, err := s.repo.Resolve(tctx, tag); err == nil {
			return failMutation("CONFLICT", "Target OCI tag already exists and allowTagOverwrite is false.", false, http.StatusConflict, "", map[string]string{"tag": tag})
		} else if !errors.Is(err, errdef.ErrNotFound) {
			return ociErrorEnvelope(s, err, true)
		}
	}

	cfgBytes, err := json.Marshal(captured.Chart.Metadata)
	if err != nil {
		return failMutation("CHART_INVALID", "Could not serialize chart metadata for OCI config.", false, 0, "", nil)
	}
	cfgDesc := spec.Descriptor{
		MediaType: registry.ConfigMediaType,
		Digest:    digest.FromBytes(cfgBytes),
		Size:      int64(len(cfgBytes)),
	}
	chartDesc := spec.Descriptor{
		MediaType: registry.ChartLayerMediaType,
		Digest:    digest.FromBytes(captured.ArchiveRaw),
		Size:      int64(len(captured.ArchiveRaw)),
	}
	layers := []spec.Descriptor{chartDesc}
	var provDesc spec.Descriptor
	if len(provBytes) > 0 {
		provDesc = spec.Descriptor{
			MediaType: registry.ProvLayerMediaType,
			Digest:    digest.FromBytes(provBytes),
			Size:      int64(len(provBytes)),
		}
		layers = append(layers, provDesc)
	}
	// Sort layers by digest for deterministic manifest encoding (matching pkg/registry/client.go).
	slices.SortFunc(layers, func(a, b spec.Descriptor) int {
		return strings.Compare(string(a.Digest), string(b.Digest))
	})
	manifest := spec.Manifest{
		MediaType:   spec.MediaTypeImageManifest,
		Config:      cfgDesc,
		Layers:      layers,
		Annotations: ociAnnotations,
	}
	manifest.SchemaVersion = 2
	manifestBytes, err := json.Marshal(manifest)
	if err != nil {
		return failMutation("INTERNAL_ERROR", "Could not marshal OCI manifest.", false, 0, "", nil)
	}
	manifestDesc := spec.Descriptor{
		MediaType: spec.MediaTypeImageManifest,
		Digest:    digest.FromBytes(manifestBytes),
		Size:      int64(len(manifestBytes)),
	}

	// Push blobs then tag manifest.
	if err := s.repo.Push(tctx, cfgDesc, bytes.NewReader(cfgBytes)); err != nil {
		return ociErrorEnvelope(s, err, true)
	}
	if err := s.repo.Push(tctx, chartDesc, bytes.NewReader(captured.ArchiveRaw)); err != nil {
		return ociErrorEnvelope(s, err, true)
	}
	if len(provBytes) > 0 {
		if err := s.repo.Push(tctx, provDesc, bytes.NewReader(provBytes)); err != nil {
			return ociErrorEnvelope(s, err, true)
		}
	}
	if err := s.repo.PushReference(tctx, manifestDesc, bytes.NewReader(manifestBytes), tag); err != nil {
		return ociErrorEnvelope(s, err, true)
	}

	out := pushOCIResult{
		Outcome:          "PUBLISHED",
		Tag:              tag,
		ManifestDigest:   manifestDesc.Digest.String(),
		ChartSHA256:      captured.ArchiveSHA,
		ProvenancePushed: len(provBytes) > 0,
	}
	if len(provBytes) > 0 {
		out.ProvenanceSHA256 = sha256Hex(provBytes)
	}
	return okEnvelope(out)
}

func pullChartArchiveFromOCI(ctx context.Context, conn ociConnectionInput, chartName, versionConstraint string) ([]byte, *v2.Chart, string, error) {
	vc := strings.TrimSpace(versionConstraint)
	sel := ociSelectorInput{Kind: "VERSION_CONSTRAINT", Value: vc}
	if vc == "" {
		sel = ociSelectorInput{Kind: "VERSION_CONSTRAINT", Value: "*"}
	} else if _, err := semver.NewConstraint(vc); err != nil {
		sel = ociSelectorInput{Kind: "TAG", Value: strings.ReplaceAll(vc, "+", "_")}
	}
	pullRaw, merr := json.Marshal(ociResolveRequest{
		Connection: conn,
		Selector:   sel,
	})
	if merr != nil {
		return nil, nil, "", &depPullError{apiErr: &apiError{Code: "INTERNAL_ERROR", Message: "Could not encode OCI dependency request."}}
	}
	pullEnv := handlePullOCI(ctx, pullRaw)
	if !pullEnv.OK {
		if pullEnv.Error != nil {
			cp := *pullEnv.Error
			return nil, nil, "", &depPullError{apiErr: &cp}
		}
		return nil, nil, "", &depPullError{apiErr: &apiError{Code: "REGISTRY_UNAVAILABLE", Message: "OCI dependency pull failed"}}
	}
	pulled, ok := pullEnv.Result.(pullOCIResult)
	if !ok {
		return nil, nil, "", &depPullError{apiErr: &apiError{Code: "INTERNAL_ERROR", Message: "Unexpected OCI pull result."}}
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
	if chartName != "" && ch.Name() != chartName {
		return nil, nil, "", &depPullError{apiErr: &apiError{Code: "DEPENDENCY_VERSION_MISMATCH", Message: "Pulled OCI chart name does not match dependency name."}}
	}
	return pulled.Archive.Archive, ch, pulled.Archive.SHA256, nil
}

// --- Generic OCI artifacts (pullOciArtifact / pushOciArtifact) ---

type pullOCIArtifactRequest struct {
	Connection            ociConnectionInput `json:"connection"`
	Reference             string             `json:"reference"` // tag or sha256:... digest
	ExpectedDigest        string             `json:"expectedDigest,omitempty"`
	ExpectedPayloadSHA256 string             `json:"expectedPayloadSha256,omitempty"`
}

type pullOCIArtifactResult struct {
	Reference      string            `json:"reference"`
	ManifestDigest string            `json:"manifestDigest"`
	ArtifactType   string            `json:"artifactType,omitempty"`
	MediaType      string            `json:"mediaType"`
	PayloadBase64  []byte            `json:"payloadBase64"`
	PayloadSHA256  string            `json:"payloadSha256"`
	Size           int64             `json:"size"`
	Annotations    map[string]string `json:"annotations,omitempty"`
	SubjectDigest  string            `json:"subjectDigest,omitempty"`
}

func handlePullOCIArtifact(ctx context.Context, raw json.RawMessage) envelope {
	var req pullOCIArtifactRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid pullOciArtifact request.")
	}
	ref := strings.TrimSpace(req.Reference)
	if ref == "" {
		return failDetails("INVALID_REQUEST", "reference is required.", map[string]string{"field": "reference"})
	}
	s, err := newOCISession(req.Connection, false)
	if err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	defer s.close()
	tctx, cancel := context.WithTimeout(ctx, s.timeout)
	defer cancel()

	desc, rc, err := s.repo.FetchReference(tctx, ref)
	if err != nil {
		return ociErrorEnvelope(s, err, false)
	}
	if desc.Size > ociMetadataMaxBytes {
		_ = rc.Close()
		return fail("INPUT_LIMIT", "OCI artifact manifest exceeds 4 MiB limit.")
	}
	manifestBytes, err := content.ReadAll(rc, desc)
	_ = rc.Close()
	if err != nil {
		return ociErrorEnvelope(s, err, false)
	}
	if req.ExpectedDigest != "" && desc.Digest.String() != req.ExpectedDigest {
		return fail("DIGEST_MISMATCH", "OCI artifact manifest digest did not match expectedDigest.")
	}

	var manifest spec.Manifest
	if err := json.Unmarshal(manifestBytes, &manifest); err != nil || len(manifest.Layers) == 0 {
		return fail("MANIFEST_INVALID", "OCI artifact manifest is invalid or contains no payload layers.")
	}
	layer := manifest.Layers[0]
	if layer.Size > maxArchiveBytes {
		return fail("INPUT_LIMIT", "OCI artifact payload exceeds 8 MiB limit.")
	}
	lrc, err := s.repo.Fetch(tctx, layer)
	if err != nil {
		return ociErrorEnvelope(s, err, false)
	}
	payload, err := content.ReadAll(lrc, layer)
	_ = lrc.Close()
	if err != nil {
		return ociErrorEnvelope(s, err, false)
	}
	payloadSHA := sha256Hex(payload)
	if req.ExpectedPayloadSHA256 != "" && payloadSHA != strings.ToLower(strings.TrimSpace(req.ExpectedPayloadSHA256)) {
		return fail("DIGEST_MISMATCH", "OCI artifact payload SHA-256 did not match expectedPayloadSha256.")
	}
	artType := manifest.ArtifactType
	if artType == "" {
		artType = manifest.Config.MediaType
	}
	out := pullOCIArtifactResult{
		Reference:      ref,
		ManifestDigest: desc.Digest.String(),
		ArtifactType:   artType,
		MediaType:      layer.MediaType,
		PayloadBase64:  payload,
		PayloadSHA256:  payloadSHA,
		Size:           int64(len(payload)),
		Annotations:    cloneStringMap(manifest.Annotations),
	}
	if manifest.Subject != nil && manifest.Subject.Digest != "" {
		out.SubjectDigest = manifest.Subject.Digest.String()
	}
	return okEnvelope(out)
}

type pushOCIArtifactRequest struct {
	Connection        ociConnectionInput `json:"connection"`
	Tag               string             `json:"tag,omitempty"`
	ArtifactType      string             `json:"artifactType"`
	MediaType         string             `json:"mediaType,omitempty"`
	PayloadBase64     string             `json:"payloadBase64"`
	Annotations       map[string]string  `json:"annotations,omitempty"`
	SubjectDigest     string             `json:"subjectDigest,omitempty"`
	AllowTagOverwrite bool               `json:"allowTagOverwrite,omitempty"`
}

type pushOCIArtifactResult struct {
	Outcome        string `json:"outcome"` // PUBLISHED
	Tag            string `json:"tag,omitempty"`
	ManifestDigest string `json:"manifestDigest"`
	ArtifactType   string `json:"artifactType"`
	MediaType      string `json:"mediaType"`
	PayloadSHA256  string `json:"payloadSha256"`
	Size           int64  `json:"size"`
	SubjectDigest  string `json:"subjectDigest,omitempty"`
}

func handlePushOCIArtifact(ctx context.Context, raw json.RawMessage) envelope {
	var req pushOCIArtifactRequest
	if err := strictDecode(raw, &req); err != nil {
		return failMutation("INVALID_REQUEST", "Invalid pushOciArtifact request.", false, 0, "", nil)
	}
	tag := strings.TrimSpace(req.Tag)
	subjectDigest := strings.TrimSpace(req.SubjectDigest)
	if tag == "" && subjectDigest == "" {
		return failMutation("INVALID_REQUEST", "tag or subjectDigest is required.", false, 0, "", map[string]string{"field": "tag"})
	}
	if tag != "" && !ociTagPattern.MatchString(tag) {
		return failMutation("INVALID_REQUEST", "Invalid OCI tag format.", false, 0, "", map[string]string{"field": "tag"})
	}
	if subjectDigest != "" && (!strings.HasPrefix(subjectDigest, "sha256:") || !sha256Pattern.MatchString(strings.TrimPrefix(subjectDigest, "sha256:"))) {
		return failMutation("INVALID_REQUEST", "subjectDigest must be sha256:<64-hex>.", false, 0, "", map[string]string{"field": "subjectDigest"})
	}
	artType := strings.TrimSpace(req.ArtifactType)
	if artType == "" {
		return failMutation("INVALID_REQUEST", "artifactType is required.", false, 0, "", map[string]string{"field": "artifactType"})
	}
	mediaType := strings.TrimSpace(req.MediaType)
	if mediaType == "" {
		mediaType = artType
	}
	if err := validateOCIAnnotations(req.Annotations); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "annotations"})
	}
	payload, err := decodeStrictBase64(req.PayloadBase64, maxArchiveBytes)
	if err != nil {
		return failMutation("INVALID_REQUEST", "Invalid payloadBase64.", false, 0, "", map[string]string{"field": "payloadBase64"})
	}

	s, err := newOCISession(req.Connection, true)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", nil)
	}
	defer s.close()
	tctx, cancel := context.WithTimeout(ctx, s.timeout)
	defer cancel()

	var subjectDesc *spec.Descriptor
	if subjectDigest != "" {
		resolvedSub, err := s.repo.Resolve(tctx, subjectDigest)
		if err != nil {
			return ociErrorEnvelope(s, err, true)
		}
		subjectDesc = &resolvedSub
	}

	if tag != "" && !req.AllowTagOverwrite {
		if _, err := s.repo.Resolve(tctx, tag); err == nil {
			return failMutation("CONFLICT", "Target OCI tag already exists and allowTagOverwrite is false.", false, http.StatusConflict, "", map[string]string{"tag": tag})
		} else if !errors.Is(err, errdef.ErrNotFound) {
			return ociErrorEnvelope(s, err, true)
		}
	}

	emptyCfg := []byte("{}")
	cfgDesc := spec.Descriptor{
		MediaType: spec.MediaTypeEmptyJSON,
		Digest:    digest.FromBytes(emptyCfg),
		Size:      int64(len(emptyCfg)),
	}
	layerDesc := spec.Descriptor{
		MediaType: mediaType,
		Digest:    digest.FromBytes(payload),
		Size:      int64(len(payload)),
	}
	manifest := spec.Manifest{
		MediaType:    spec.MediaTypeImageManifest,
		ArtifactType: artType,
		Config:       cfgDesc,
		Layers:       []spec.Descriptor{layerDesc},
		Subject:      subjectDesc,
		Annotations:  cloneStringMap(req.Annotations),
	}
	manifest.SchemaVersion = 2
	manifestBytes, err := json.Marshal(manifest)
	if err != nil {
		return failMutation("INTERNAL_ERROR", "Could not marshal OCI artifact manifest.", false, 0, "", nil)
	}
	manifestDesc := spec.Descriptor{
		MediaType: spec.MediaTypeImageManifest,
		Digest:    digest.FromBytes(manifestBytes),
		Size:      int64(len(manifestBytes)),
	}

	if err := s.repo.Push(tctx, cfgDesc, bytes.NewReader(emptyCfg)); err != nil {
		return ociErrorEnvelope(s, err, true)
	}
	if err := s.repo.Push(tctx, layerDesc, bytes.NewReader(payload)); err != nil {
		return ociErrorEnvelope(s, err, true)
	}
	if tag != "" {
		if err := s.repo.PushReference(tctx, manifestDesc, bytes.NewReader(manifestBytes), tag); err != nil {
			return ociErrorEnvelope(s, err, true)
		}
	} else {
		if err := s.repo.Push(tctx, manifestDesc, bytes.NewReader(manifestBytes)); err != nil {
			return ociErrorEnvelope(s, err, true)
		}
	}

	return okEnvelope(pushOCIArtifactResult{
		Outcome:        "PUBLISHED",
		Tag:            tag,
		ManifestDigest: manifestDesc.Digest.String(),
		ArtifactType:   artType,
		MediaType:      mediaType,
		PayloadSHA256:  sha256Hex(payload),
		Size:           int64(len(payload)),
		SubjectDigest:  subjectDigest,
	})
}

// --- listOciReferrers (OCI 1.1 Referrers API with automatic tag-schema fallback) ---

type listOCIReferrersRequest struct {
	Connection    ociConnectionInput `json:"connection"`
	SubjectDigest string             `json:"subjectDigest"`
	ArtifactType  string             `json:"artifactType,omitempty"`
	Limit         int                `json:"limit,omitempty"`
}

type ociReferrerDescriptorDTO struct {
	MediaType    string            `json:"mediaType"`
	Digest       string            `json:"digest"`
	Size         int64             `json:"size"`
	ArtifactType string            `json:"artifactType,omitempty"`
	Annotations  map[string]string `json:"annotations,omitempty"`
}

type listOCIReferrersResult struct {
	SubjectDigest string                     `json:"subjectDigest"`
	Referrers     []ociReferrerDescriptorDTO `json:"referrers"`
}

func handleListOCIReferrers(ctx context.Context, raw json.RawMessage) envelope {
	var req listOCIReferrersRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid listOciReferrers request.")
	}
	subjectDigest := strings.TrimSpace(req.SubjectDigest)
	if !strings.HasPrefix(subjectDigest, "sha256:") || !sha256Pattern.MatchString(strings.TrimPrefix(subjectDigest, "sha256:")) {
		return failDetails("INVALID_REQUEST", "subjectDigest must be sha256:<64-hex>.", map[string]string{"field": "subjectDigest"})
	}
	if req.Limit < 0 || req.Limit > ociMaxReferrersLimit {
		return failDetails("INVALID_REQUEST", "limit must be 0..1024.", map[string]string{"field": "limit"})
	}
	s, err := newOCISession(req.Connection, false)
	if err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	defer s.close()
	tctx, cancel := context.WithTimeout(ctx, s.timeout)
	defer cancel()

	subjectDesc, err := s.repo.Resolve(tctx, subjectDigest)
	if err != nil {
		return ociErrorEnvelope(s, err, false)
	}
	limit := req.Limit
	if limit == 0 {
		limit = ociMaxReferrersLimit
	}
	referrers := []ociReferrerDescriptorDTO{}
	stopErr := errors.New("STOP_LIMIT")
	err = s.repo.Referrers(tctx, subjectDesc, strings.TrimSpace(req.ArtifactType), func(page []spec.Descriptor) error {
		for _, d := range page {
			referrers = append(referrers, ociReferrerDescriptorDTO{
				MediaType:    d.MediaType,
				Digest:       d.Digest.String(),
				Size:         d.Size,
				ArtifactType: d.ArtifactType,
				Annotations:  cloneStringMap(d.Annotations),
			})
			if len(referrers) >= limit {
				return stopErr
			}
		}
		return nil
	})
	if err != nil && !errors.Is(err, stopErr) {
		return ociErrorEnvelope(s, err, false)
	}
	return okEnvelope(listOCIReferrersResult{
		SubjectDigest: subjectDigest,
		Referrers:     referrers,
	})
}
