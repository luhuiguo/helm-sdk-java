// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"time"
	"unicode/utf8"

	"helm.sh/helm/v4/pkg/chart/common"
	chartutil "helm.sh/helm/v4/pkg/chart/common/util"
	v2 "helm.sh/helm/v4/pkg/chart/v2"
	helmlint "helm.sh/helm/v4/pkg/chart/v2/lint"
	"helm.sh/helm/v4/pkg/chart/v2/lint/support"
	"helm.sh/helm/v4/pkg/chart/v2/loader"
	v2util "helm.sh/helm/v4/pkg/chart/v2/util"
	"helm.sh/helm/v4/pkg/engine"
	v1release "helm.sh/helm/v4/pkg/release/v1"
	releaseutil "helm.sh/helm/v4/pkg/release/v1/util"
	"sigs.k8s.io/yaml"
)

const (
	maxSourceDateEpoch = 253402300799 // 9999-12-31T23:59:59Z
	maxPackageName     = 240
	maxLintDiagnostics = 1024
	maxShowTextBytes   = 8 << 20
)

// --- show ---

type showRequest struct {
	Source  chartInput `json:"source"`
	Section string     `json:"section"`
}

type chartFileDTO struct {
	Path string `json:"path"`
	Text string `json:"text"`
}

type chartMaintainerDTO struct {
	Name  string `json:"name,omitempty"`
	Email string `json:"email,omitempty"`
	URL   string `json:"url,omitempty"`
}

type chartDependencyDTO struct {
	Name       string   `json:"name"`
	Version    string   `json:"version,omitempty"`
	Repository string   `json:"repository,omitempty"`
	Alias      string   `json:"alias,omitempty"`
	Condition  string   `json:"condition,omitempty"`
	Tags       []string `json:"tags,omitempty"`
	Enabled    *bool    `json:"enabled,omitempty"`
}

type chartMetadataDTO struct {
	APIVersion   string               `json:"apiVersion,omitempty"`
	Name         string               `json:"name"`
	Version      string               `json:"version"`
	AppVersion   string               `json:"appVersion,omitempty"`
	Type         string               `json:"type,omitempty"`
	Description  string               `json:"description,omitempty"`
	Home         string               `json:"home,omitempty"`
	Icon         string               `json:"icon,omitempty"`
	KubeVersion  string               `json:"kubeVersion,omitempty"`
	Deprecated   bool                 `json:"deprecated,omitempty"`
	Keywords     []string             `json:"keywords,omitempty"`
	Sources      []string             `json:"sources,omitempty"`
	Annotations  map[string]string    `json:"annotations,omitempty"`
	Maintainers  []chartMaintainerDTO `json:"maintainers,omitempty"`
	Dependencies []chartDependencyDTO `json:"dependencies,omitempty"`
}

type showResult struct {
	Section    string            `json:"section"`
	ChartYAML  *string           `json:"chartYaml,omitempty"`
	Metadata   *chartMetadataDTO `json:"metadata,omitempty"`
	ValuesYAML *string           `json:"valuesYaml,omitempty"`
	Readme     *chartFileDTO     `json:"readme,omitempty"`
	CRDs       []chartFileDTO    `json:"crds"`
}

func summarizeChartMetadata(m *v2.Metadata) *chartMetadataDTO {
	if m == nil {
		return nil
	}
	dto := &chartMetadataDTO{
		APIVersion:  m.APIVersion,
		Name:        m.Name,
		Version:     m.Version,
		AppVersion:  m.AppVersion,
		Type:        m.Type,
		Description: m.Description,
		Home:        m.Home,
		Icon:        m.Icon,
		KubeVersion: m.KubeVersion,
		Deprecated:  m.Deprecated,
		Keywords:    slices.Clone(m.Keywords),
		Sources:     slices.Clone(m.Sources),
		Annotations: cloneStringMap(m.Annotations),
	}
	if len(m.Maintainers) > 0 {
		dto.Maintainers = make([]chartMaintainerDTO, 0, len(m.Maintainers))
		for _, mt := range m.Maintainers {
			if mt == nil {
				continue
			}
			dto.Maintainers = append(dto.Maintainers, chartMaintainerDTO{
				Name:  mt.Name,
				Email: mt.Email,
				URL:   mt.URL,
			})
		}
	}
	if len(m.Dependencies) > 0 {
		dto.Dependencies = make([]chartDependencyDTO, 0, len(m.Dependencies))
		for _, d := range m.Dependencies {
			if d == nil {
				continue
			}
			dep := chartDependencyDTO{
				Name:       d.Name,
				Version:    d.Version,
				Repository: d.Repository,
				Alias:      d.Alias,
				Condition:  d.Condition,
				Tags:       slices.Clone(d.Tags),
			}
			if d.Enabled {
				t := true
				dep.Enabled = &t
			}
			dto.Dependencies = append(dto.Dependencies, dep)
		}
	}
	return dto
}

func handleShow(ctx context.Context, raw json.RawMessage) envelope {
	var req showRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid show request.")
	}
	switch req.Section {
	case "CHART", "VALUES", "README", "CRDS", "ALL":
	default:
		return failDetails("INVALID_REQUEST", "Unsupported show section.", map[string]string{"field": "section"})
	}
	captured, err := loadHelmChart(ctx, req.Source)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	ch := captured.Chart
	out := showResult{Section: req.Section, CRDs: []chartFileDTO{}}
	totalText := 0

	addText := func(text string) bool {
		if !utf8.ValidString(text) || totalText+len(text) > maxShowTextBytes {
			return false
		}
		totalText += len(text)
		return true
	}

	if req.Section == "CHART" || req.Section == "ALL" {
		metaBytes, err := yaml.Marshal(ch.Metadata)
		if err != nil {
			return fail("CHART_INVALID", "Could not serialize Chart.yaml metadata.")
		}
		text := string(metaBytes)
		if !addText(text) {
			return fail("OUTPUT_LIMIT", "Chart metadata exceeds show output limit.")
		}
		out.ChartYAML = &text
		out.Metadata = summarizeChartMetadata(ch.Metadata)
	}
	if req.Section == "VALUES" || req.Section == "ALL" {
		for _, f := range ch.Raw {
			if f.Name == "values.yaml" {
				text := string(f.Data)
				if !addText(text) {
					return fail("OUTPUT_LIMIT", "Values YAML exceeds show output limit or is not valid UTF-8.")
				}
				out.ValuesYAML = &text
				break
			}
		}
	}
	if req.Section == "README" || req.Section == "ALL" {
		var picked *chartFileDTO
		for _, candidate := range []string{"readme.md", "readme.txt", "readme"} {
			for _, f := range ch.Files {
				if strings.EqualFold(f.Name, candidate) {
					text := string(f.Data)
					if !addText(text) {
						return fail("OUTPUT_LIMIT", "README exceeds show output limit or is not valid UTF-8.")
					}
					picked = &chartFileDTO{Path: f.Name, Text: text}
					break
				}
			}
			if picked != nil {
				break
			}
		}
		out.Readme = picked
	}
	if req.Section == "CRDS" || req.Section == "ALL" {
		crds := collectChartCRDs(ch, "")
		slices.SortFunc(crds, func(a, b chartFileDTO) int {
			return strings.Compare(a.Path, b.Path)
		})
		for _, c := range crds {
			if !addText(c.Text) {
				return fail("OUTPUT_LIMIT", "CRD files exceed show output limit or are not valid UTF-8.")
			}
		}
		out.CRDs = crds
	}
	return okEnvelope(out)
}

func collectChartCRDs(ch *v2.Chart, prefix string) []chartFileDTO {
	var out []chartFileDTO
	for _, f := range ch.Files {
		if strings.HasPrefix(f.Name, "crds/") && (strings.HasSuffix(f.Name, ".yaml") || strings.HasSuffix(f.Name, ".yml") || strings.HasSuffix(f.Name, ".json")) {
			p := f.Name
			if prefix != "" {
				p = prefix + "/" + p
			}
			out = append(out, chartFileDTO{Path: p, Text: string(f.Data)})
		}
	}
	for _, dep := range ch.Dependencies() {
		subPrefix := "charts/" + dep.Name()
		if prefix != "" {
			subPrefix = prefix + "/" + subPrefix
		}
		out = append(out, collectChartCRDs(dep, subPrefix)...)
	}
	return out
}

// --- template ---

type templateRequest struct {
	Source               chartInput              `json:"source"`
	ReleaseName          string                  `json:"releaseName"`
	Namespace            string                  `json:"namespace"`
	Values               *valuesInput            `json:"values,omitempty"`
	KubeVersion          string                  `json:"kubeVersion,omitempty"`
	APIVersions          []string                `json:"apiVersions,omitempty"`
	IsUpgrade            bool                    `json:"isUpgrade,omitempty"`
	Revision             int                     `json:"revision,omitempty"`
	IncludeCRDs          bool                    `json:"includeCrds,omitempty"`
	SkipSchemaValidation bool                    `json:"skipSchemaValidation,omitempty"`
	Strict               bool                    `json:"strict,omitempty"`
	EnableDNS            bool                    `json:"enableDns,omitempty"`
	SubNotes             bool                    `json:"subNotes,omitempty"`
	SkipTests            bool                    `json:"skipTests,omitempty"`
	ShowOnly             []string                `json:"showOnly,omitempty"`
	Connection           *clusterConnectionInput `json:"connection,omitempty"`
	PostRenderer         *postRendererSpec       `json:"postRenderer,omitempty"`
	TimeoutMillis        int                     `json:"timeoutMillis,omitempty"`
}

type templateHookDTO struct {
	Name     string `json:"name"`
	Path     string `json:"path"`
	Manifest string `json:"manifest"`
}

type templateResult struct {
	Manifest string             `json:"manifest"`
	Hooks    []templateHookDTO  `json:"hooks"`
	Notes    string             `json:"notes,omitempty"`
	CRDs     []chartFileDTO     `json:"crds"`
	Cluster  *clusterVersionDTO `json:"cluster,omitempty"`
}

var templateLocationPattern = regexp.MustCompile(`([A-Za-z0-9_./-]+/templates/[A-Za-z0-9_./-]+):(\d+)`)

func handleTemplate(ctx context.Context, raw json.RawMessage) envelope {
	var req templateRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid template request.")
	}
	if v2util.ValidateReleaseName(req.ReleaseName) != nil {
		return failDetails("INVALID_REQUEST", "Invalid release name.", map[string]string{"field": "releaseName"})
	}
	if len(req.Namespace) == 0 || len(req.Namespace) > 63 || !namespacePattern.MatchString(req.Namespace) {
		return failDetails("INVALID_REQUEST", "Invalid namespace.", map[string]string{"field": "namespace"})
	}
	if req.Revision < 0 {
		return failDetails("INVALID_REQUEST", "Revision must be >= 0.", map[string]string{"field": "revision"})
	}
	rev := req.Revision
	if rev == 0 {
		rev = 1
	}
	timeout := 30 * time.Second
	if req.TimeoutMillis > 0 {
		if req.TimeoutMillis > 600_000 {
			return failDetails("INVALID_REQUEST", "Timeout exceeds 600000 ms.", map[string]string{"field": "timeoutMillis"})
		}
		timeout = time.Duration(req.TimeoutMillis) * time.Millisecond
	}
	tctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()

	pr, prStrat, err := newDeclarativePostRenderer(req.PostRenderer)
	if err != nil {
		return failDetails("INVALID_REQUEST", err.Error(), map[string]string{"field": "postRenderer"})
	}

	captured, err := loadHelmChart(tctx, req.Source)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	ch := captured.Chart
	if ch.Metadata.Type == "library" {
		return fail("CHART_INVALID", "Library charts cannot be rendered directly.")
	}
	vals, err := resolveValues(req.Values)
	if err != nil {
		return chartErrorEnvelope(err)
	}

	caps := common.DefaultCapabilities.Copy()
	if v := helmVersion(); v != "" {
		caps.HelmVersion.Version = v
	}

	var session *clusterSession
	if req.Connection != nil {
		session, err = openClusterSession(tctx, *req.Connection, true)
		if err != nil {
			return classifyClusterError(nil, err, false)
		}
		defer session.close()
		cv, err := session.probeVersion()
		if err != nil {
			return classifyClusterError(session, err, false)
		}
		if req.KubeVersion == "" && cv.ServerVersion != "" {
			if kv, kerr := parseKubeVersion(cv.ServerVersion); kerr == nil {
				caps.KubeVersion = *kv
			}
		}
		if len(req.APIVersions) == 0 {
			if cs, cerr := session.clientset(); cerr == nil {
				if _, lists, derr := cs.Discovery().ServerGroupsAndResources(); derr == nil || len(lists) > 0 {
					for _, list := range lists {
						if list == nil || list.GroupVersion == "" {
							continue
						}
						caps.APIVersions = append(caps.APIVersions, list.GroupVersion)
						for _, r := range list.APIResources {
							if r.Kind != "" && !strings.Contains(r.Name, "/") {
								caps.APIVersions = append(caps.APIVersions, list.GroupVersion+"/"+r.Kind)
							}
						}
					}
				}
			}
		}
	}

	if req.KubeVersion != "" {
		kv, err := parseKubeVersion(req.KubeVersion)
		if err != nil {
			return failDetails("INVALID_REQUEST", "Invalid kubeVersion.", map[string]string{"field": "kubeVersion"})
		}
		caps.KubeVersion = *kv
	}
	if len(req.APIVersions) > 0 {
		caps.APIVersions = append(caps.APIVersions, req.APIVersions...)
	}
	if constraint := ch.Metadata.KubeVersion; constraint != "" &&
		!v2util.IsCompatibleRange(constraint, caps.KubeVersion.String()) {
		return failDetails(
			"INCOMPATIBLE_KUBERNETES_VERSION",
			"Chart kubeVersion constraint is incompatible with target Kubernetes capabilities.",
			map[string]string{"kubeVersion": caps.KubeVersion.String()},
		)
	}
	if err := v2util.ProcessDependencies(ch, vals); err != nil {
		return fail("CHART_INVALID", "Failed to process vendored chart dependencies.")
	}
	if !req.SkipSchemaValidation {
		coalescedForSchema, cerr := chartutil.CoalesceValues(ch, vals)
		if cerr != nil {
			return fail("INVALID_VALUES", "Chart values could not be coalesced for rendering.")
		}
		if err := chartutil.ValidateAgainstSchema(ch, coalescedForSchema); err != nil {
			return failDetails("SCHEMA_VALIDATION_FAILED", "Values failed chart JSON schema validation.", map[string]string{
				"detail": sanitizeSchemaError(err),
			})
		}
	}
	relOpts := common.ReleaseOptions{
		Name:      req.ReleaseName,
		Namespace: req.Namespace,
		IsInstall: !req.IsUpgrade,
		IsUpgrade: req.IsUpgrade,
		Revision:  rev,
	}
	renderVals, err := chartutil.ToRenderValuesWithSchemaValidation(ch, vals, relOpts, caps, true)
	if err != nil {
		return fail("INVALID_VALUES", "Chart values could not be coalesced for rendering.")
	}

	var eng engine.Engine
	if session != nil {
		eng = engine.New(session.restConfig)
	}
	eng.Strict = req.Strict
	eng.EnableDNS = req.EnableDNS

	rendered, err := eng.RenderWithContext(tctx, ch, renderVals)
	if err != nil {
		if errors.Is(tctx.Err(), context.Canceled) {
			return fail("CANCELLED", "Template rendering was cancelled.")
		}
		if errors.Is(tctx.Err(), context.DeadlineExceeded) {
			return fail("TIMEOUT", "Template rendering timed out.")
		}
		return failDetails("RENDER_ERROR", "Helm failed to render chart templates.", extractTemplateErrorLocation(err))
	}

	if pr != nil {
		rendered, err = applyPostRendererToRenderedFiles(rendered, pr, prStrat)
		if err != nil {
			return fail("RENDER_ERROR", "Post-renderer failed.")
		}
	}

	var notesBuf strings.Builder
	filtered := make(map[string]string, len(rendered))
	total := 0
	names := make([]string, 0, len(rendered))
	for name := range rendered {
		names = append(names, name)
	}
	slices.Sort(names)
	for _, name := range names {
		body := rendered[name]
		if strings.HasSuffix(name, "/NOTES.txt") || path.Base(name) == "NOTES.txt" {
			// Match official Helm: include subchart NOTES.txt only when subNotes=true.
			if !req.SubNotes && strings.Contains(name, "/charts/") {
				continue
			}
			if len(body) > maxManifestSize-total {
				return fail("OUTPUT_LIMIT", "Rendered output exceeds 8 MiB limit.")
			}
			total += len(body)
			if notesBuf.Len() > 0 && !strings.HasSuffix(notesBuf.String(), "\n") {
				notesBuf.WriteByte('\n')
			}
			notesBuf.WriteString(body)
			continue
		}
		if len(req.ShowOnly) > 0 && !matchesShowOnly(name, req.ShowOnly) {
			continue
		}
		if len(body) > maxManifestSize-total {
			return fail("OUTPUT_LIMIT", "Rendered output exceeds 8 MiB limit.")
		}
		total += len(body)
		filtered[name] = body
	}

	hooks, manifests, err := releaseutil.SortManifests(filtered, caps.APIVersions, releaseutil.InstallOrder)
	if err != nil {
		return fail("RENDER_ERROR", "Rendered templates did not produce valid Kubernetes YAML.")
	}

	var b strings.Builder
	for _, m := range manifests {
		if b.Len()+len(m.Name)+len(m.Content)+20 > maxManifestSize {
			return fail("OUTPUT_LIMIT", "Rendered manifest exceeds 8 MiB limit.")
		}
		b.WriteString("---\n# Source: ")
		b.WriteString(m.Name)
		b.WriteByte('\n')
		b.WriteString(m.Content)
		if !strings.HasSuffix(m.Content, "\n") {
			b.WriteByte('\n')
		}
	}
	hookDTOs := make([]templateHookDTO, 0, len(hooks))
	for _, h := range hooks {
		if req.SkipTests && isTestHookEvent(h.Events) {
			continue
		}
		hookDTOs = append(hookDTOs, templateHookDTO{
			Name:     h.Name,
			Path:     h.Path,
			Manifest: h.Manifest,
		})
	}
	crds := []chartFileDTO{}
	if req.IncludeCRDs {
		crds = collectChartCRDs(ch, "")
		slices.SortFunc(crds, func(a, b chartFileDTO) int {
			return strings.Compare(a.Path, b.Path)
		})
		for _, c := range crds {
			if total+len(c.Text) > maxManifestSize {
				return fail("OUTPUT_LIMIT", "Rendered output with CRDs exceeds 8 MiB limit.")
			}
			total += len(c.Text)
		}
	}

	outRes := templateResult{
		Manifest: b.String(),
		Hooks:    hookDTOs,
		Notes:    notesBuf.String(),
		CRDs:     crds,
	}
	if session != nil {
		ci := session.clusterInfo()
		outRes.Cluster = &ci
	}
	return okEnvelope(outRes)
}

func isTestHookEvent(events []v1release.HookEvent) bool {
	return slices.Contains(events, v1release.HookTest)
}

func matchesShowOnly(renderedName string, showOnly []string) bool {
	relWithoutRoot := renderedName
	if _, after, ok := strings.Cut(renderedName, "/"); ok {
		relWithoutRoot = after
	}
	for _, pattern := range showOnly {
		clean := strings.TrimPrefix(strings.ReplaceAll(pattern, "\\", "/"), "./")
		if renderedName == clean || relWithoutRoot == clean || strings.HasSuffix(renderedName, "/"+clean) {
			return true
		}
		if matched, err := path.Match(clean, renderedName); err == nil && matched {
			return true
		}
		if matched, err := path.Match(clean, relWithoutRoot); err == nil && matched {
			return true
		}
	}
	return false
}

func extractTemplateErrorLocation(err error) map[string]string {
	if err == nil {
		return nil
	}
	msg := err.Error()
	details := map[string]string{}
	if m := templateLocationPattern.FindStringSubmatch(msg); len(m) == 3 {
		details["template"] = m[1]
		details["line"] = m[2]
	}
	// Classify error kind without echoing user values.
	switch {
	case strings.Contains(msg, "nil pointer"):
		details["reason"] = "NIL_POINTER_EVALUATION"
	case strings.Contains(msg, "function") && strings.Contains(msg, "not defined"):
		details["reason"] = "UNDEFINED_FUNCTION"
	case strings.Contains(msg, "unexpected"):
		details["reason"] = "SYNTAX_ERROR"
	case strings.Contains(msg, "fail"):
		details["reason"] = "TEMPLATE_FAIL_CALL"
	default:
		details["reason"] = "TEMPLATE_EXECUTION_ERROR"
	}
	return details
}

func sanitizeSchemaError(err error) string {
	if err == nil {
		return "schema mismatch"
	}
	// Extract only the schema path/rule summary; cap length and strip value excerpts.
	lines := strings.Split(err.Error(), "\n")
	var safe []string
	for _, line := range lines {
		trimmed := strings.TrimSpace(line)
		if trimmed == "" {
			continue
		}
		// Avoid echoing concrete scalar values after "got " if present.
		if idx := strings.Index(trimmed, ", got "); idx > 0 {
			trimmed = trimmed[:idx]
		}
		safe = append(safe, trimmed)
		if len(safe) >= 3 {
			break
		}
	}
	joined := strings.Join(safe, "; ")
	if len(joined) > 256 {
		joined = joined[:256] + "..."
	}
	return joined
}

// --- package ---

type packageRequest struct {
	ChartPath              string `json:"chartPath"`
	SourceDateEpochSeconds *int64 `json:"sourceDateEpochSeconds,omitempty"`
	Version                string `json:"version,omitempty"`
	AppVersion             string `json:"appVersion,omitempty"`
}

type packageResult struct {
	FileName string `json:"fileName"`
	Archive  []byte `json:"archiveBase64"`
	SHA256   string `json:"sha256"`
}

func packageFileName(ch *v2.Chart) (string, bool) {
	name, version := ch.Metadata.Name, ch.Metadata.Version
	filename := name + "-" + version + ".tgz"
	return filename, len(filename) <= maxPackageName &&
		packageNamePattern.MatchString(name) && portableName(name) &&
		packageVersionPattern.MatchString(version) && portableName(filename)
}

func handlePackage(ctx context.Context, raw json.RawMessage) (resp envelope) {
	var req packageRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid package request.")
	}
	if !localChartPath(req.ChartPath) {
		return failDetails("INVALID_REQUEST", "Provide an absolute local chart directory path.", map[string]string{"field": "chartPath"})
	}
	if req.SourceDateEpochSeconds != nil && (*req.SourceDateEpochSeconds < 0 || *req.SourceDateEpochSeconds > maxSourceDateEpoch) {
		return failDetails("INVALID_REQUEST", "sourceDateEpochSeconds out of valid UTC range.", map[string]string{"field": "sourceDateEpochSeconds"})
	}
	captured, err := loadHelmChart(ctx, chartInput{Type: "DIRECTORY", Path: req.ChartPath})
	if err != nil {
		return chartErrorEnvelope(err)
	}
	ch := captured.Chart
	if req.Version != "" {
		ch.Metadata.Version = req.Version
	}
	if req.AppVersion != "" {
		ch.Metadata.AppVersion = req.AppVersion
	}
	fileName, ok := packageFileName(ch)
	if !ok {
		return fail("PACKAGE_ERROR", "Chart name or version is invalid for a portable .tgz filename.")
	}
	if req.SourceDateEpochSeconds != nil {
		ch.StampModTimes(time.Unix(*req.SourceDateEpochSeconds, 0))
	}
	dir, err := newScratchDirectory()
	if err != nil {
		return fail("PACKAGE_ERROR", "Could not allocate private scratch directory.")
	}
	defer func() {
		if rerr := os.RemoveAll(dir); rerr != nil {
			resp = fail("PACKAGE_ERROR", "Private scratch directory cleanup failed.")
		}
	}()

	expectedPath := filepath.Join(dir, fileName)
	f, err := os.OpenFile(expectedPath, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
	if err != nil {
		return fail("PACKAGE_ERROR", "Could not prepare scratch archive file.")
	}
	if err := f.Close(); err != nil {
		return fail("PACKAGE_ERROR", "Could not prepare scratch archive file.")
	}
	actualPath, err := v2util.Save(ch, dir)
	if err != nil || actualPath != expectedPath {
		return fail("PACKAGE_ERROR", "Helm failed to package the chart.")
	}
	archiveBytes, err := readLocalFileBounded(actualPath, maxArchiveBytes)
	if err != nil {
		if errors.Is(err, errChartLimit) {
			return fail("OUTPUT_LIMIT", "Packaged archive exceeds 8 MiB limit.")
		}
		return fail("PACKAGE_ERROR", "Could not read packaged chart archive.")
	}
	// Reload via official Helm archive loader to prove archive integrity.
	reloaded, err := loader.LoadArchive(bytes.NewReader(archiveBytes))
	if err != nil || reloaded == nil || reloaded.Metadata == nil || reloaded.Name() != ch.Name() || reloaded.Metadata.Version != ch.Metadata.Version {
		return fail("PACKAGE_ERROR", "Packaged archive failed integrity reload verification.")
	}
	return okEnvelope(packageResult{
		FileName: fileName,
		Archive:  archiveBytes,
		SHA256:   sha256Hex(archiveBytes),
	})
}

// --- lint ---

type lintRequest struct {
	Source               chartInput   `json:"source"`
	Namespace            string       `json:"namespace"`
	Values               *valuesInput `json:"values,omitempty"`
	Strict               bool         `json:"strict"`
	KubeVersion          string       `json:"kubeVersion,omitempty"`
	WithSubcharts        bool         `json:"withSubcharts,omitempty"`
	SkipSchemaValidation bool         `json:"skipSchemaValidation,omitempty"`
}

type lintDiagnosticDTO struct {
	Severity string `json:"severity"`
	Path     string `json:"path"`
	Code     string `json:"code"`
	Message  string `json:"message"`
}

type lintResult struct {
	Passed      bool                `json:"passed"`
	Diagnostics []lintDiagnosticDTO `json:"diagnostics"`
}

func handleLint(ctx context.Context, raw json.RawMessage) (resp envelope) {
	var req lintRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid lint request.")
	}
	if len(req.Namespace) == 0 || len(req.Namespace) > 63 || !namespacePattern.MatchString(req.Namespace) {
		return failDetails("INVALID_REQUEST", "Invalid namespace.", map[string]string{"field": "namespace"})
	}
	vals, err := resolveValues(req.Values)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	captured, err := captureChartInput(ctx, req.Source)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	dir, err := newScratchDirectory()
	if err != nil {
		return fail("LINT_ERROR", "Could not allocate private scratch directory.")
	}
	defer func() {
		if rerr := os.RemoveAll(dir); rerr != nil {
			resp = fail("LINT_ERROR", "Private scratch directory cleanup failed.")
		}
	}()
	chartRoot := filepath.Join(dir, "chart")
	if err := os.MkdirAll(chartRoot, 0700); err != nil {
		return fail("LINT_ERROR", "Could not create scratch chart directory.")
	}
	if err := materializeChart(captured, chartRoot); err != nil {
		return fail("LINT_ERROR", "Could not stage chart for linting.")
	}

	var opts []helmlint.LinterOption
	if req.KubeVersion != "" {
		kv, err := parseKubeVersion(req.KubeVersion)
		if err != nil {
			return failDetails("INVALID_REQUEST", "Invalid kubeVersion.", map[string]string{"field": "kubeVersion"})
		}
		opts = append(opts, helmlint.WithKubeVersion(kv))
	}
	if req.SkipSchemaValidation {
		opts = append(opts, helmlint.WithSkipSchemaValidation(true))
	}

	type lintTarget struct {
		pathPrefix string
		chartDir   string
		subVals    map[string]any
	}
	targets := []lintTarget{{pathPrefix: "", chartDir: chartRoot, subVals: vals}}
	if req.WithSubcharts {
		chartsSubDir := filepath.Join(chartRoot, "charts")
		if entries, err := os.ReadDir(chartsSubDir); err == nil {
			slices.SortFunc(entries, func(a, b os.DirEntry) int { return strings.Compare(a.Name(), b.Name()) })
			for i, entry := range entries {
				full := filepath.Join(chartsSubDir, entry.Name())
				subName := strings.TrimSuffix(strings.TrimSuffix(entry.Name(), ".tgz"), ".tar.gz")
				var subVals map[string]any
				if vals != nil {
					if m, ok := vals[subName].(map[string]any); ok {
						subVals = m
					}
				}
				if entry.IsDir() {
					targets = append(targets, lintTarget{
						pathPrefix: "charts/" + entry.Name(),
						chartDir:   full,
						subVals:    subVals,
					})
				} else if strings.HasSuffix(entry.Name(), ".tgz") || strings.HasSuffix(entry.Name(), ".tar.gz") {
					if rawTgz, rerr := readLocalFileBounded(full, maxArchiveBytes); rerr == nil {
						if capSub, cerr := readChartArchiveBytes(ctx, rawTgz, ""); cerr == nil {
							subStage := filepath.Join(dir, fmt.Sprintf("sub-%d", i))
							if os.MkdirAll(subStage, 0700) == nil && materializeChart(capSub, subStage) == nil {
								targets = append(targets, lintTarget{
									pathPrefix: "charts/" + entry.Name(),
									chartDir:   subStage,
									subVals:    subVals,
								})
							}
						}
					}
				}
			}
		}
	}

	out := lintResult{
		Passed:      true,
		Diagnostics: make([]lintDiagnosticDTO, 0),
	}
	for _, tgt := range targets {
		report := helmlint.RunAll(tgt.chartDir, tgt.subVals, req.Namespace, opts...)
		if len(out.Diagnostics)+len(report.Messages) > maxLintDiagnostics {
			return fail("OUTPUT_LIMIT", "Helm reported more than 1,024 lint diagnostics.")
		}
		for _, m := range report.Messages {
			var sev string
			switch m.Severity {
			case support.InfoSev:
				sev = "INFO"
			case support.WarningSev:
				sev = "WARNING"
				if req.Strict {
					out.Passed = false
				}
			case support.ErrorSev:
				sev = "ERROR"
				out.Passed = false
			default:
				sev = "ERROR"
				out.Passed = false
			}
			p, code := classifyLintPath(m.Path)
			if tgt.pathPrefix != "" {
				if p == "." {
					p = tgt.pathPrefix
				} else {
					p = tgt.pathPrefix + "/" + p
				}
			}
			msg := sanitizeLintMessage(m.Err, dir, code)
			out.Diagnostics = append(out.Diagnostics, lintDiagnosticDTO{
				Severity: sev,
				Path:     p,
				Code:     code,
				Message:  msg,
			})
		}
	}
	return okEnvelope(out)
}

func classifyLintPath(raw string) (string, string) {
	name := filepath.ToSlash(strings.TrimSpace(raw))
	name = strings.TrimPrefix(name, "./")
	switch {
	case name == "Chart.yaml":
		return name, "CHART_METADATA"
	case name == "values.yaml":
		return name, "VALUES"
	case name == "templates" || name == "templates/" || strings.HasPrefix(name, "templates/"):
		return strings.TrimSuffix(name, "/"), "TEMPLATES"
	case name == "crds" || name == "crds/" || strings.HasPrefix(name, "crds/"):
		return strings.TrimSuffix(name, "/"), "CRDS"
	case name == "" || name == ".":
		return ".", "CHART_STRUCTURE"
	default:
		if validRelativePath(name) {
			return name, "CHART_STRUCTURE"
		}
		return ".", "CHART_STRUCTURE"
	}
}

// sanitizeLintMessage preserves actionable Helm lint rule explanations while
// scrubbing private scratch paths and bounding length.
func sanitizeLintMessage(err error, scratchDir, code string) string {
	if err == nil {
		return "Helm reported a lint finding."
	}
	msg := sanitizeForDiagnostic(err.Error(), scratchDir, 512)
	// Strip potential rendered YAML dumps after multi-line template errors.
	if code == "TEMPLATES" {
		if idx := strings.Index(msg, "\n---\n"); idx > 0 {
			msg = strings.TrimSpace(msg[:idx])
		}
	}
	if msg == "" {
		return "Helm reported a lint finding."
	}
	return msg
}

// --- coalesceValues & validateValues ---

type valuesActionRequest struct {
	Source chartInput   `json:"source"`
	Values *valuesInput `json:"values,omitempty"`
}

type coalesceValuesResult struct {
	Values     map[string]any `json:"values"`
	ValuesYAML string         `json:"valuesYaml"`
}

func handleCoalesceValues(ctx context.Context, raw json.RawMessage) envelope {
	var req valuesActionRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid coalesceValues request.")
	}
	captured, err := loadHelmChart(ctx, req.Source)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	vals, err := resolveValues(req.Values)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	coalesced, err := chartutil.CoalesceValues(captured.Chart, vals)
	if err != nil {
		return fail("INVALID_VALUES", "Failed to coalesce values with chart defaults.")
	}
	yamlBytes, err := yaml.Marshal(coalesced)
	if err != nil {
		return fail("INTERNAL_ERROR", "Failed to serialize coalesced values.")
	}
	if len(yamlBytes) > maxManifestSize {
		return fail("OUTPUT_LIMIT", "Coalesced values exceed output size limit.")
	}
	return okEnvelope(coalesceValuesResult{
		Values:     coalesced,
		ValuesYAML: string(yamlBytes),
	})
}

type validateValuesResult struct {
	Valid     bool   `json:"valid"`
	HasSchema bool   `json:"hasSchema"`
	Detail    string `json:"detail,omitempty"`
}

func handleValidateValues(ctx context.Context, raw json.RawMessage) envelope {
	var req valuesActionRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid validateValues request.")
	}
	captured, err := loadHelmChart(ctx, req.Source)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	vals, err := resolveValues(req.Values)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	coalesced, err := chartutil.CoalesceValues(captured.Chart, vals)
	if err != nil {
		return fail("INVALID_VALUES", "Failed to coalesce values with chart defaults.")
	}
	hasSchema := len(captured.Chart.Schema) > 0
	if !hasSchema {
		return okEnvelope(validateValuesResult{Valid: true, HasSchema: false})
	}
	if err := chartutil.ValidateAgainstSchema(captured.Chart, coalesced); err != nil {
		return okEnvelope(validateValuesResult{
			Valid:     false,
			HasSchema: true,
			Detail:    sanitizeSchemaError(err),
		})
	}
	return okEnvelope(validateValuesResult{Valid: true, HasSchema: true})
}

// --- createChart (helm create / CreateFrom) ---

type createChartRequest struct {
	Name                   string      `json:"name"`
	Version                string      `json:"version,omitempty"`
	AppVersion             string      `json:"appVersion,omitempty"`
	Description            string      `json:"description,omitempty"`
	Starter                *chartInput `json:"starter,omitempty"`
	SourceDateEpochSeconds *int64      `json:"sourceDateEpochSeconds,omitempty"`
}

type createChartResult struct {
	Archive packageResult  `json:"archive"`
	Files   []chartFileDTO `json:"files"`
}

func handleCreateChart(ctx context.Context, raw json.RawMessage) (resp envelope) {
	var req createChartRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid createChart request.")
	}
	if !packageNamePattern.MatchString(req.Name) || !portableName(req.Name) {
		return failDetails("INVALID_REQUEST", "Invalid chart name.", map[string]string{"field": "name"})
	}
	if req.Version != "" && !packageVersionPattern.MatchString(req.Version) {
		return failDetails("INVALID_REQUEST", "Invalid chart version.", map[string]string{"field": "version"})
	}
	if req.SourceDateEpochSeconds != nil && (*req.SourceDateEpochSeconds < 0 || *req.SourceDateEpochSeconds > maxSourceDateEpoch) {
		return failDetails("INVALID_REQUEST", "sourceDateEpochSeconds out of valid UTC range.", map[string]string{"field": "sourceDateEpochSeconds"})
	}

	dir, err := newScratchDirectory()
	if err != nil {
		return fail("PACKAGE_ERROR", "Could not allocate private scratch directory.")
	}
	defer func() {
		if rerr := os.RemoveAll(dir); rerr != nil {
			resp = fail("PACKAGE_ERROR", "Private scratch directory cleanup failed.")
		}
	}()

	outRoot := filepath.Join(dir, "out")
	if err := os.MkdirAll(outRoot, 0700); err != nil {
		return fail("PACKAGE_ERROR", "Could not prepare scratch output directory.")
	}

	var createdDir string
	if req.Starter != nil {
		starterCap, err := captureChartInput(ctx, *req.Starter)
		if err != nil {
			return chartErrorEnvelope(err)
		}
		starterDir := filepath.Join(dir, "starter")
		if err := os.MkdirAll(starterDir, 0700); err != nil {
			return fail("PACKAGE_ERROR", "Could not prepare scratch starter directory.")
		}
		if err := materializeChart(starterCap, starterDir); err != nil {
			return fail("PACKAGE_ERROR", "Could not stage starter chart.")
		}
		meta := &v2.Metadata{
			APIVersion:  v2.APIVersionV2,
			Name:        req.Name,
			Version:     "0.1.0",
			AppVersion:  "1.16.0",
			Description: "A Helm chart for Kubernetes",
			Type:        "application",
		}
		if req.Version != "" {
			meta.Version = req.Version
		}
		if req.AppVersion != "" {
			meta.AppVersion = req.AppVersion
		}
		if req.Description != "" {
			meta.Description = req.Description
		}
		if err := v2util.CreateFrom(meta, outRoot, starterDir); err != nil {
			return fail("PACKAGE_ERROR", "Helm failed to scaffold chart from starter.")
		}
		createdDir = filepath.Join(outRoot, req.Name)
	} else {
		createdDir, err = v2util.Create(req.Name, outRoot)
		if err != nil {
			return fail("PACKAGE_ERROR", "Helm failed to scaffold chart.")
		}
	}

	ch, err := loader.LoadDir(createdDir)
	if err != nil || ch == nil || ch.Metadata == nil {
		return fail("PACKAGE_ERROR", "Scaffolded chart failed Helm reload.")
	}
	metaChanged := false
	if req.Version != "" && ch.Metadata.Version != req.Version {
		ch.Metadata.Version = req.Version
		metaChanged = true
	}
	if req.AppVersion != "" && ch.Metadata.AppVersion != req.AppVersion {
		ch.Metadata.AppVersion = req.AppVersion
		metaChanged = true
	}
	if req.Description != "" && ch.Metadata.Description != req.Description {
		ch.Metadata.Description = req.Description
		metaChanged = true
	}
	if metaChanged {
		metaBytes, err := yaml.Marshal(ch.Metadata)
		if err != nil {
			return fail("PACKAGE_ERROR", "Could not serialize updated Chart.yaml.")
		}
		if err := os.WriteFile(filepath.Join(createdDir, "Chart.yaml"), metaBytes, 0600); err != nil {
			return fail("PACKAGE_ERROR", "Could not write updated Chart.yaml.")
		}
		ch, err = loader.LoadDir(createdDir)
		if err != nil {
			return fail("PACKAGE_ERROR", "Updated scaffolded chart failed Helm reload.")
		}
	}

	if req.SourceDateEpochSeconds != nil {
		ch.StampModTimes(time.Unix(*req.SourceDateEpochSeconds, 0))
	}
	pkgDir := filepath.Join(dir, "pkg")
	if err := os.MkdirAll(pkgDir, 0700); err != nil {
		return fail("PACKAGE_ERROR", "Could not create scratch package directory.")
	}
	savedPath, err := v2util.Save(ch, pkgDir)
	if err != nil {
		return fail("PACKAGE_ERROR", "Could not package scaffolded chart.")
	}
	archiveBytes, err := readLocalFileBounded(savedPath, maxArchiveBytes)
	if err != nil {
		return fail("PACKAGE_ERROR", "Could not read packaged scaffolded chart.")
	}

	files := make([]chartFileDTO, 0, len(ch.Raw))
	totalText := 0
	for _, f := range ch.Raw {
		if !utf8.Valid(f.Data) {
			continue
		}
		text := string(f.Data)
		if totalText+len(text) > maxShowTextBytes {
			return fail("OUTPUT_LIMIT", "Scaffolded chart files exceed text limit.")
		}
		totalText += len(text)
		files = append(files, chartFileDTO{Path: f.Name, Text: text})
	}
	slices.SortFunc(files, func(a, b chartFileDTO) int {
		return strings.Compare(a.Path, b.Path)
	})

	fileName, ok := packageFileName(ch)
	if !ok {
		fileName = filepath.Base(savedPath)
	}
	return okEnvelope(createChartResult{
		Archive: packageResult{
			FileName: fileName,
			Archive:  archiveBytes,
			SHA256:   sha256Hex(archiveBytes),
		},
		Files: files,
	})
}
