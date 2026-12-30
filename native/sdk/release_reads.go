// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"strings"
	"time"

	"github.com/fluxcd/cli-utils/pkg/kstatus/status"
	"helm.sh/helm/v4/pkg/action"
	ci "helm.sh/helm/v4/pkg/chart"
	v2 "helm.sh/helm/v4/pkg/chart/v2"
	v2util "helm.sh/helm/v4/pkg/chart/v2/util"
	v1release "helm.sh/helm/v4/pkg/release/v1"
	appsv1 "k8s.io/api/apps/v1"
	apierrors "k8s.io/apimachinery/pkg/api/errors"
	metav1 "k8s.io/apimachinery/pkg/apis/meta/v1"
	"k8s.io/apimachinery/pkg/apis/meta/v1/unstructured"
	"k8s.io/apimachinery/pkg/runtime"
	"k8s.io/apimachinery/pkg/runtime/schema"
	syaml "sigs.k8s.io/yaml"
)

type releaseRefInput struct {
	Namespace string `json:"namespace"`
	Name      string `json:"name"`
}

func validateReleaseRef(ref releaseRefInput) error {
	if len(ref.Namespace) == 0 || len(ref.Namespace) > 63 || !namespacePattern.MatchString(ref.Namespace) {
		return fmt.Errorf("invalid namespace")
	}
	if v2util.ValidateReleaseName(ref.Name) != nil {
		return fmt.Errorf("invalid release name")
	}
	return nil
}

type releaseSummaryDTO struct {
	Name          string            `json:"name"`
	Namespace     string            `json:"namespace"`
	Revision      int               `json:"revision"`
	Status        string            `json:"status"`
	ChartName     string            `json:"chartName"`
	ChartVersion  string            `json:"chartVersion"`
	AppVersion    string            `json:"appVersion,omitempty"`
	Description   string            `json:"description,omitempty"`
	ApplyMethod   string            `json:"applyMethod"`
	FirstDeployed string            `json:"firstDeployed,omitempty"`
	LastDeployed  string            `json:"lastDeployed,omitempty"`
	Deleted       string            `json:"deleted,omitempty"`
	Labels        map[string]string `json:"labels,omitempty"`
}

func summarizeV1Release(rel *v1release.Release) releaseSummaryDTO {
	if rel == nil {
		return releaseSummaryDTO{}
	}
	out := releaseSummaryDTO{
		Name:        rel.Name,
		Namespace:   rel.Namespace,
		Revision:    rel.Version,
		ApplyMethod: normalizeApplyMethod(rel.ApplyMethod),
		Labels:      cloneStringMap(rel.Labels),
	}
	if rel.Info != nil {
		out.Status = normalizeStatus(rel.Info.Status.String())
		out.Description = rel.Info.Description
		if !rel.Info.FirstDeployed.IsZero() {
			out.FirstDeployed = rel.Info.FirstDeployed.UTC().Format(time.RFC3339)
		}
		if !rel.Info.LastDeployed.IsZero() {
			out.LastDeployed = rel.Info.LastDeployed.UTC().Format(time.RFC3339)
		}
		if !rel.Info.Deleted.IsZero() {
			out.Deleted = rel.Info.Deleted.UTC().Format(time.RFC3339)
		}
	}
	if rel.Chart != nil && rel.Chart.Metadata != nil {
		out.ChartName = rel.Chart.Metadata.Name
		out.ChartVersion = rel.Chart.Metadata.Version
		out.AppVersion = rel.Chart.Metadata.AppVersion
	}
	return out
}

func normalizeApplyMethod(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "ssa", "server_side":
		return "SERVER_SIDE"
	default:
		return "CLIENT_SIDE"
	}
}

func normalizeStatus(raw string) string {
	return strings.ToUpper(strings.ReplaceAll(strings.TrimSpace(raw), "-", "_"))
}

// --- listReleases ---

type listReleasesRequest struct {
	Connection    clusterConnectionInput `json:"connection"`
	Namespace     string                 `json:"namespace,omitempty"`
	AllNamespaces bool                   `json:"allNamespaces,omitempty"`
	Filter        string                 `json:"filter,omitempty"`
	Selector      string                 `json:"selector,omitempty"`
	Statuses      []string               `json:"statuses,omitempty"`
	Sort          string                 `json:"sort,omitempty"` // NAME_ASC | NAME_DESC | DATE_ASC | DATE_DESC
	Limit         int                    `json:"limit,omitempty"`
	Offset        int                    `json:"offset,omitempty"`
}

type releasePageResult struct {
	Cluster  clusterVersionDTO   `json:"cluster"`
	Releases []releaseSummaryDTO `json:"releases"`
	Total    int                 `json:"total"`
}

func handleListReleases(ctx context.Context, raw json.RawMessage) envelope {
	var req listReleasesRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid listReleases request.")
	}
	if !req.AllNamespaces {
		if len(req.Namespace) == 0 || len(req.Namespace) > 63 || !namespacePattern.MatchString(req.Namespace) {
			return failDetails("INVALID_REQUEST", "Provide a valid namespace or set allNamespaces=true.", map[string]string{"field": "namespace"})
		}
	}
	if req.Limit < 0 || req.Offset < 0 {
		return fail("INVALID_REQUEST", "limit and offset must be >= 0.")
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	_, _ = session.probeVersion()
	ns := req.Namespace
	if req.AllNamespaces {
		ns = ""
	}
	cfg, err := session.actionConfig(ns)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	lister := action.NewList(cfg)
	lister.AllNamespaces = req.AllNamespaces
	lister.Filter = req.Filter
	lister.Selector = req.Selector
	if len(req.Statuses) == 0 {
		lister.StateMask = action.ListDeployed | action.ListFailed |
			action.ListPendingInstall | action.ListPendingUpgrade | action.ListPendingRollback
	} else {
		var mask action.ListStates
		for _, s := range req.Statuses {
			switch normalizeStatus(s) {
			case "DEPLOYED":
				mask |= action.ListDeployed
			case "FAILED":
				mask |= action.ListFailed
			case "UNINSTALLED":
				mask |= action.ListUninstalled
			case "SUPERSEDED":
				mask |= action.ListSuperseded
			case "UNINSTALLING":
				mask |= action.ListUninstalling
			case "PENDING_INSTALL":
				mask |= action.ListPendingInstall
			case "PENDING_UPGRADE":
				mask |= action.ListPendingUpgrade
			case "PENDING_ROLLBACK":
				mask |= action.ListPendingRollback
			case "PENDING":
				mask |= action.ListPendingInstall | action.ListPendingUpgrade | action.ListPendingRollback
			default:
				return failDetails("INVALID_REQUEST", "Unsupported release status filter.", map[string]string{"status": s})
			}
		}
		lister.StateMask = mask
	}
	// Fetch all matched releases and apply deterministic sorting & paging ourselves
	// so we are insulated from upstream Helm v4.3.3 ByDateAsc/ByDateDesc inversion.
	lister.All = true

	rels, err := lister.Run()
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	summaries := make([]releaseSummaryDTO, 0, len(rels))
	for _, r := range rels {
		if v1, ok := r.(*v1release.Release); ok && v1 != nil {
			summaries = append(summaries, summarizeV1Release(v1))
		}
	}
	sortReleaseSummaries(summaries, req.Sort)
	total := len(summaries)
	if req.Offset >= len(summaries) {
		summaries = []releaseSummaryDTO{}
	} else {
		summaries = summaries[req.Offset:]
		if req.Limit > 0 && len(summaries) > req.Limit {
			summaries = summaries[:req.Limit]
		}
	}
	return okEnvelope(releasePageResult{
		Cluster:  session.clusterInfo(),
		Releases: summaries,
		Total:    total,
	})
}

func sortReleaseSummaries(items []releaseSummaryDTO, sortMode string) {
	switch strings.ToUpper(sortMode) {
	case "NAME_DESC":
		slices.SortFunc(items, func(a, b releaseSummaryDTO) int { return strings.Compare(b.Name, a.Name) })
	case "DATE_ASC":
		slices.SortFunc(items, func(a, b releaseSummaryDTO) int {
			if c := strings.Compare(a.LastDeployed, b.LastDeployed); c != 0 {
				return c
			}
			return strings.Compare(a.Name, b.Name)
		})
	case "DATE_DESC":
		slices.SortFunc(items, func(a, b releaseSummaryDTO) int {
			if c := strings.Compare(b.LastDeployed, a.LastDeployed); c != 0 {
				return c
			}
			return strings.Compare(a.Name, b.Name)
		})
	default: // NAME_ASC
		slices.SortFunc(items, func(a, b releaseSummaryDTO) int { return strings.Compare(a.Name, b.Name) })
	}
}

// --- history ---

type historyRequest struct {
	Connection clusterConnectionInput `json:"connection"`
	Release    releaseRefInput        `json:"release"`
	Max        int                    `json:"max,omitempty"`
}

func handleHistory(ctx context.Context, raw json.RawMessage) envelope {
	var req historyRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid history request.")
	}
	if err := validateReleaseRef(req.Release); err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	if req.Max < 0 || req.Max > 1024 {
		return failDetails("INVALID_REQUEST", "max must be 0..1024.", map[string]string{"field": "max"})
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	_, _ = session.probeVersion()
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	hist := action.NewHistory(cfg)
	if req.Max > 0 {
		hist.Max = req.Max
	}
	rels, err := hist.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	summaries := make([]releaseSummaryDTO, 0, len(rels))
	for _, r := range rels {
		if v1, ok := r.(*v1release.Release); ok && v1 != nil {
			summaries = append(summaries, summarizeV1Release(v1))
		}
	}
	// Newest revision first.
	slices.SortFunc(summaries, func(a, b releaseSummaryDTO) int {
		return b.Revision - a.Revision
	})
	return okEnvelope(releasePageResult{
		Cluster:  session.clusterInfo(),
		Releases: summaries,
		Total:    len(summaries),
	})
}

// --- getRelease / getReleaseValues / getReleaseContent ---

type getReleaseRequest struct {
	Connection clusterConnectionInput `json:"connection"`
	Release    releaseRefInput        `json:"release"`
	Revision   int                    `json:"revision,omitempty"`
}

type releaseMetadataResult struct {
	Cluster clusterVersionDTO `json:"cluster"`
	Release releaseSummaryDTO `json:"release"`
}

func handleGetRelease(ctx context.Context, raw json.RawMessage) envelope {
	var req getReleaseRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid getRelease request.")
	}
	if err := validateReleaseRef(req.Release); err != nil || req.Revision < 0 {
		return fail("INVALID_REQUEST", "Invalid release reference or revision.")
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	_, _ = session.probeVersion()
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	getter := action.NewGet(cfg)
	getter.Version = req.Revision
	res, err := getter.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	v1, ok := res.(*v1release.Release)
	if !ok || v1 == nil {
		return fail("INTERNAL_ERROR", "Unexpected Helm release object type.")
	}
	return okEnvelope(releaseMetadataResult{
		Cluster: session.clusterInfo(),
		Release: summarizeV1Release(v1),
	})
}

// --- getReleaseMetadata (official helm get metadata) ---

type releaseMetadataDependencyDTO struct {
	Name       string `json:"name"`
	Version    string `json:"version"`
	Repository string `json:"repository,omitempty"`
}

type releaseMetadataInfoResult struct {
	Cluster      clusterVersionDTO              `json:"cluster"`
	Name         string                         `json:"name"`
	Namespace    string                         `json:"namespace"`
	Revision     int                            `json:"revision"`
	Status       string                         `json:"status"`
	ChartName    string                         `json:"chartName"`
	ChartVersion string                         `json:"chartVersion"`
	AppVersion   string                         `json:"appVersion,omitempty"`
	DeployedAt   string                         `json:"deployedAt,omitempty"`
	ApplyMethod  string                         `json:"applyMethod"`
	Annotations  map[string]string              `json:"annotations,omitempty"`
	Labels       map[string]string              `json:"labels,omitempty"`
	Dependencies []releaseMetadataDependencyDTO `json:"dependencies"`
}

func handleGetReleaseMetadata(ctx context.Context, raw json.RawMessage) envelope {
	var req getReleaseRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid getReleaseMetadata request.")
	}
	if err := validateReleaseRef(req.Release); err != nil || req.Revision < 0 {
		return fail("INVALID_REQUEST", "Invalid release reference or revision.")
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	_, _ = session.probeVersion()
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	gm := action.NewGetMetadata(cfg)
	gm.Version = req.Revision
	meta, err := gm.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	deps := make([]releaseMetadataDependencyDTO, 0, len(meta.Dependencies))
	for _, dep := range meta.Dependencies {
		switch d := dep.(type) {
		case *v2.Dependency:
			if d != nil {
				deps = append(deps, releaseMetadataDependencyDTO{
					Name:       d.Name,
					Version:    d.Version,
					Repository: d.Repository,
				})
			}
		case v2.Dependency:
			deps = append(deps, releaseMetadataDependencyDTO{
				Name:       d.Name,
				Version:    d.Version,
				Repository: d.Repository,
			})
		default:
			if ac, err := ci.NewDependencyAccessor(dep); err == nil {
				deps = append(deps, releaseMetadataDependencyDTO{Name: ac.Name()})
			}
		}
	}
	return okEnvelope(releaseMetadataInfoResult{
		Cluster:      session.clusterInfo(),
		Name:         meta.Name,
		Namespace:    meta.Namespace,
		Revision:     meta.Revision,
		Status:       normalizeStatus(meta.Status),
		ChartName:    meta.Chart,
		ChartVersion: meta.Version,
		AppVersion:   meta.AppVersion,
		DeployedAt:   meta.DeployedAt,
		ApplyMethod:  normalizeApplyMethod(meta.ApplyMethod),
		Annotations:  cloneStringMap(meta.Annotations),
		Labels:       cloneStringMap(meta.Labels),
		Dependencies: deps,
	})
}

type getReleaseValuesRequest struct {
	Connection clusterConnectionInput `json:"connection"`
	Release    releaseRefInput        `json:"release"`
	Revision   int                    `json:"revision,omitempty"`
	Mode       string                 `json:"mode"` // SUPPLIED | COMPUTED
}

type releaseValuesResult struct {
	Cluster    clusterVersionDTO `json:"cluster"`
	Release    releaseRefInput   `json:"release"`
	Revision   int               `json:"revision"`
	Mode       string            `json:"mode"`
	Values     map[string]any    `json:"values"`
	ValuesJSON string            `json:"valuesJson,omitempty"`
}

func handleGetReleaseValues(ctx context.Context, raw json.RawMessage) envelope {
	var req getReleaseValuesRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid getReleaseValues request.")
	}
	if err := validateReleaseRef(req.Release); err != nil || req.Revision < 0 {
		return fail("INVALID_REQUEST", "Invalid release reference or revision.")
	}
	mode := strings.ToUpper(req.Mode)
	if mode != "SUPPLIED" && mode != "COMPUTED" {
		return failDetails("INVALID_REQUEST", "Mode must be SUPPLIED or COMPUTED.", map[string]string{"field": "mode"})
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	_, _ = session.probeVersion()
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	// Resolve exact revision for reporting.
	getAct := action.NewGet(cfg)
	getAct.Version = req.Revision
	relObj, err := getAct.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	v1Rel, ok := relObj.(*v1release.Release)
	if !ok || v1Rel == nil {
		return fail("INTERNAL_ERROR", "Unexpected release type.")
	}
	gv := action.NewGetValues(cfg)
	gv.Version = v1Rel.Version
	gv.AllValues = mode == "COMPUTED"
	vals, err := gv.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	if vals == nil {
		vals = map[string]any{}
	}
	encoded, err := json.Marshal(vals)
	if err != nil {
		return fail("INTERNAL_ERROR", "Could not serialize release values.")
	}
	if len(encoded) > maxManifestSize {
		return fail("OUTPUT_LIMIT", "Release values exceed 8 MiB limit.")
	}
	return okEnvelope(releaseValuesResult{
		Cluster:  session.clusterInfo(),
		Release:  req.Release,
		Revision: v1Rel.Version,
		Mode:     mode,
		Values:   vals,
	})
}

type getReleaseContentRequest struct {
	Connection clusterConnectionInput `json:"connection"`
	Release    releaseRefInput        `json:"release"`
	Revision   int                    `json:"revision,omitempty"`
	Section    string                 `json:"section"` // MANIFEST | NOTES | HOOKS
}

type releaseHookDTO struct {
	Name           string   `json:"name"`
	Kind           string   `json:"kind"`
	Path           string   `json:"path"`
	Manifest       string   `json:"manifest"`
	ManifestSHA256 string   `json:"manifestSha256"`
	Events         []string `json:"events"`
	Weight         int      `json:"weight"`
	DeletePolicies []string `json:"deletePolicies"`
	LastRunPhase   string   `json:"lastRunPhase,omitempty"`
}

type releaseContentResult struct {
	Cluster clusterVersionDTO `json:"cluster"`
	Release releaseSummaryDTO `json:"release"`
	Section string            `json:"section"`
	Text    *string           `json:"text,omitempty"`
	Hooks   []releaseHookDTO  `json:"hooks,omitempty"`
}

func handleGetReleaseContent(ctx context.Context, raw json.RawMessage) envelope {
	var req getReleaseContentRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid getReleaseContent request.")
	}
	if err := validateReleaseRef(req.Release); err != nil || req.Revision < 0 {
		return fail("INVALID_REQUEST", "Invalid release reference or revision.")
	}
	section := strings.ToUpper(req.Section)
	if section != "MANIFEST" && section != "NOTES" && section != "HOOKS" {
		return failDetails("INVALID_REQUEST", "Section must be MANIFEST, NOTES, or HOOKS.", map[string]string{"field": "section"})
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	_, _ = session.probeVersion()
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	getter := action.NewGet(cfg)
	getter.Version = req.Revision
	res, err := getter.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	v1Rel, ok := res.(*v1release.Release)
	if !ok || v1Rel == nil {
		return fail("INTERNAL_ERROR", "Unexpected release type.")
	}
	out := releaseContentResult{
		Cluster: session.clusterInfo(),
		Release: summarizeV1Release(v1Rel),
		Section: section,
	}
	switch section {
	case "MANIFEST":
		if len(v1Rel.Manifest) > maxManifestSize {
			return fail("OUTPUT_LIMIT", "Release manifest exceeds 8 MiB limit.")
		}
		text := v1Rel.Manifest
		out.Text = &text
	case "NOTES":
		notes := ""
		if v1Rel.Info != nil {
			notes = v1Rel.Info.Notes
		}
		out.Text = &notes
	case "HOOKS":
		hooks := make([]releaseHookDTO, 0, len(v1Rel.Hooks))
		total := 0
		for _, h := range v1Rel.Hooks {
			if h == nil {
				continue
			}
			total += len(h.Manifest)
			if total > maxManifestSize {
				return fail("OUTPUT_LIMIT", "Release hooks exceed 8 MiB limit.")
			}
			events := make([]string, 0, len(h.Events))
			for _, ev := range h.Events {
				events = append(events, string(ev))
			}
			delPol := make([]string, 0, len(h.DeletePolicies))
			for _, dp := range h.DeletePolicies {
				delPol = append(delPol, string(dp))
			}
			hooks = append(hooks, releaseHookDTO{
				Name:           h.Name,
				Kind:           h.Kind,
				Path:           h.Path,
				Manifest:       h.Manifest,
				ManifestSHA256: sha256Hex([]byte(h.Manifest)),
				Events:         events,
				Weight:         h.Weight,
				DeletePolicies: delPol,
				LastRunPhase:   string(h.LastRun.Phase),
			})
		}
		out.Hooks = hooks
	}
	return okEnvelope(out)
}

// --- getReleaseStatus & getReleaseReadiness ---

type resourceObservationDTO struct {
	APIVersion string `json:"apiVersion"`
	Kind       string `json:"kind"`
	Namespace  string `json:"namespace"`
	Name       string `json:"name"`
	State      string `json:"state"` // PRESENT | MISSING | FORBIDDEN | UNKNOWN
	UID        string `json:"uid,omitempty"`
	Reason     string `json:"reason,omitempty"`
}

type releaseStatusResult struct {
	Cluster      clusterVersionDTO        `json:"cluster"`
	Release      releaseSummaryDTO        `json:"release"`
	Completion   string                   `json:"completion"` // COMPLETE | PARTIAL
	Observations []resourceObservationDTO `json:"observations"`
}

func handleGetReleaseStatus(ctx context.Context, raw json.RawMessage) envelope {
	var req getReleaseRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid getReleaseStatus request.")
	}
	if err := validateReleaseRef(req.Release); err != nil || req.Revision < 0 {
		return fail("INVALID_REQUEST", "Invalid release reference or revision.")
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	_, _ = session.probeVersion()
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	statusAct := action.NewStatus(cfg)
	statusAct.Version = req.Revision
	res, err := statusAct.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	v1Rel, ok := res.(*v1release.Release)
	if !ok || v1Rel == nil {
		return fail("INTERNAL_ERROR", "Unexpected release type.")
	}
	docs, err := parseManifestDocuments(v1Rel.Manifest, req.Release.Namespace)
	if err != nil {
		return fail("CLUSTER_ERROR", "Stored release manifest could not be parsed.")
	}
	dyn, err := session.dynamicClient()
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	mapper, err := cfg.RESTClientGetter.ToRESTMapper()
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	observations := make([]resourceObservationDTO, 0, len(docs))
	complete := true
	for _, doc := range docs {
		obs := resourceObservationDTO{
			APIVersion: doc.APIVersion,
			Kind:       doc.Kind,
			Namespace:  doc.Namespace,
			Name:       doc.Name,
		}
		gv, err := schema.ParseGroupVersion(doc.APIVersion)
		if err != nil {
			obs.State = "UNKNOWN"
			obs.Reason = "INVALID_API_VERSION"
			complete = false
			observations = append(observations, obs)
			continue
		}
		mapping, err := mapper.RESTMapping(schema.GroupKind{Group: gv.Group, Kind: doc.Kind}, gv.Version)
		if err != nil {
			obs.State = "UNKNOWN"
			obs.Reason = "RESOURCE_MAPPING_UNAVAILABLE"
			complete = false
			observations = append(observations, obs)
			continue
		}
		var gotErr error
		var uid string
		if mapping.Scope.Name() == "namespace" {
			obj, e := dyn.Resource(mapping.Resource).Namespace(doc.Namespace).Get(session.ctx, doc.Name, metav1.GetOptions{})
			gotErr = e
			if obj != nil {
				uid = string(obj.GetUID())
			}
		} else {
			obj, e := dyn.Resource(mapping.Resource).Get(session.ctx, doc.Name, metav1.GetOptions{})
			gotErr = e
			if obj != nil {
				uid = string(obj.GetUID())
			}
		}
		switch {
		case gotErr == nil:
			obs.State = "PRESENT"
			obs.UID = uid
		case apierrors.IsNotFound(gotErr):
			obs.State = "MISSING"
			obs.Reason = "RESOURCE_NOT_FOUND"
		case apierrors.IsForbidden(gotErr):
			obs.State = "FORBIDDEN"
			obs.Reason = "ACCESS_DENIED"
			complete = false
		default:
			obs.State = "UNKNOWN"
			obs.Reason = "OBSERVATION_FAILED"
			complete = false
		}
		observations = append(observations, obs)
	}
	completion := "COMPLETE"
	if !complete {
		completion = "PARTIAL"
	}
	return okEnvelope(releaseStatusResult{
		Cluster:      session.clusterInfo(),
		Release:      summarizeV1Release(v1Rel),
		Completion:   completion,
		Observations: observations,
	})
}

type deploymentConditionDTO struct {
	Type   string `json:"type"`
	Status string `json:"status"`
	Reason string `json:"reason,omitempty"`
}

type deploymentReadinessDTO struct {
	UID                 string                   `json:"uid"`
	ResourceVersion     string                   `json:"resourceVersion"`
	Generation          int64                    `json:"generation"`
	ObservedGeneration  int64                    `json:"observedGeneration"`
	DesiredReplicas     int32                    `json:"desiredReplicas"`
	Replicas            int32                    `json:"replicas"`
	UpdatedReplicas     int32                    `json:"updatedReplicas"`
	ReadyReplicas       int32                    `json:"readyReplicas"`
	AvailableReplicas   int32                    `json:"availableReplicas"`
	UnavailableReplicas int32                    `json:"unavailableReplicas"`
	Assessment          string                   `json:"assessment"` // AVAILABLE | NOT_AVAILABLE | STALE_GENERATION | SCALED_TO_ZERO | TERMINATING | PENDING_STATUS
	Conditions          []deploymentConditionDTO `json:"conditions"`
}

type deploymentReadinessObservationDTO struct {
	APIVersion string                  `json:"apiVersion"`
	Kind       string                  `json:"kind"`
	Namespace  string                  `json:"namespace"`
	Name       string                  `json:"name"`
	State      string                  `json:"state"` // PRESENT | MISSING | FORBIDDEN | UNKNOWN
	Reason     string                  `json:"reason,omitempty"`
	Readiness  *deploymentReadinessDTO `json:"readiness,omitempty"`
}

type resourceReadinessObservationDTO struct {
	APIVersion         string                   `json:"apiVersion"`
	Kind               string                   `json:"kind"`
	Namespace          string                   `json:"namespace"`
	Name               string                   `json:"name"`
	State              string                   `json:"state"`  // PRESENT | MISSING | FORBIDDEN | UNKNOWN
	Status             string                   `json:"status"` // CURRENT | IN_PROGRESS | FAILED | TERMINATING | NOT_FOUND | UNKNOWN
	Ready              bool                     `json:"ready"`
	Message            string                   `json:"message,omitempty"`
	UID                string                   `json:"uid,omitempty"`
	ResourceVersion    string                   `json:"resourceVersion,omitempty"`
	Generation         int64                    `json:"generation,omitempty"`
	ObservedGeneration int64                    `json:"observedGeneration,omitempty"`
	Conditions         []deploymentConditionDTO `json:"conditions"`
}

type releaseReadinessResult struct {
	Cluster        clusterVersionDTO                   `json:"cluster"`
	Release        releaseSummaryDTO                   `json:"release"`
	Completion     string                              `json:"completion"` // COMPLETE | PARTIAL
	AllReady       bool                                `json:"allReady"`
	OtherKindCount int                                 `json:"otherKindCount"`
	Deployments    []deploymentReadinessObservationDTO `json:"deployments"`
	Resources      []resourceReadinessObservationDTO   `json:"resources"`
}

func mapKStatus(s status.Status) string {
	switch s {
	case status.CurrentStatus:
		return "CURRENT"
	case status.InProgressStatus:
		return "IN_PROGRESS"
	case status.FailedStatus:
		return "FAILED"
	case status.TerminatingStatus:
		return "TERMINATING"
	case status.NotFoundStatus:
		return "NOT_FOUND"
	default:
		return "UNKNOWN"
	}
}

func handleGetReleaseReadiness(ctx context.Context, raw json.RawMessage) envelope {
	var req getReleaseRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid getReleaseReadiness request.")
	}
	if err := validateReleaseRef(req.Release); err != nil || req.Revision < 0 {
		return fail("INVALID_REQUEST", "Invalid release reference or revision.")
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	_, _ = session.probeVersion()
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	getter := action.NewGet(cfg)
	getter.Version = req.Revision
	res, err := getter.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	v1Rel, ok := res.(*v1release.Release)
	if !ok || v1Rel == nil {
		return fail("INTERNAL_ERROR", "Unexpected release type.")
	}
	docs, err := parseManifestDocuments(v1Rel.Manifest, req.Release.Namespace)
	if err != nil {
		return fail("CLUSTER_ERROR", "Stored release manifest could not be parsed.")
	}
	dyn, err := session.dynamicClient()
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	mapper, err := cfg.RESTClientGetter.ToRESTMapper()
	if err != nil {
		return classifyClusterError(session, err, false)
	}

	observations := []deploymentReadinessObservationDTO{}
	resourceObs := make([]resourceReadinessObservationDTO, 0, len(docs))
	otherKinds := 0
	complete := true
	allReady := true

	for _, doc := range docs {
		// 1. Evaluate EVERY manifest resource using Helm v4's kstatus engine!
		rObs := resourceReadinessObservationDTO{
			APIVersion: doc.APIVersion,
			Kind:       doc.Kind,
			Namespace:  doc.Namespace,
			Name:       doc.Name,
			Conditions: []deploymentConditionDTO{},
		}
		var liveObj *unstructured.Unstructured
		var getErr error
		var mappingErr error
		gv, gvErr := schema.ParseGroupVersion(doc.APIVersion)
		if gvErr != nil {
			rObs.State = "UNKNOWN"
			rObs.Status = "UNKNOWN"
			rObs.Message = "Invalid apiVersion"
			complete = false
			allReady = false
		} else if mapping, mapErr := mapper.RESTMapping(schema.GroupKind{Group: gv.Group, Kind: doc.Kind}, gv.Version); mapErr != nil {
			mappingErr = mapErr
			rObs.State = "UNKNOWN"
			rObs.Status = "UNKNOWN"
			rObs.Message = "Resource REST mapping unavailable"
			complete = false
			allReady = false
		} else {
			if mapping.Scope.Name() == "namespace" {
				liveObj, getErr = dyn.Resource(mapping.Resource).Namespace(doc.Namespace).Get(session.ctx, doc.Name, metav1.GetOptions{})
			} else {
				liveObj, getErr = dyn.Resource(mapping.Resource).Get(session.ctx, doc.Name, metav1.GetOptions{})
			}
			switch {
			case getErr == nil && liveObj != nil:
				rObs.State = "PRESENT"
				rObs.UID = string(liveObj.GetUID())
				rObs.ResourceVersion = liveObj.GetResourceVersion()
				rObs.Generation = liveObj.GetGeneration()
				if obsGen, found, _ := unstructured.NestedInt64(liveObj.Object, "status", "observedGeneration"); found {
					rObs.ObservedGeneration = obsGen
				}
				if kRes, kerr := status.Compute(liveObj); kerr == nil && kRes != nil {
					rObs.Status = mapKStatus(kRes.Status)
					rObs.Ready = kRes.Status == status.CurrentStatus
					rObs.Message = sanitizeServerWarning(kRes.Message)
					for _, c := range kRes.Conditions {
						rObs.Conditions = append(rObs.Conditions, deploymentConditionDTO{
							Type:   string(c.Type),
							Status: string(c.Status),
							Reason: c.Reason,
						})
					}
				} else {
					rObs.Status = "UNKNOWN"
					rObs.Ready = false
				}
				if !rObs.Ready {
					allReady = false
				}
			case apierrors.IsNotFound(getErr):
				rObs.State = "MISSING"
				rObs.Status = "NOT_FOUND"
				rObs.Message = "Resource not found"
				allReady = false
			case apierrors.IsForbidden(getErr):
				rObs.State = "FORBIDDEN"
				rObs.Status = "UNKNOWN"
				rObs.Message = "Access denied"
				complete = false
				allReady = false
			default:
				rObs.State = "UNKNOWN"
				rObs.Status = "UNKNOWN"
				rObs.Message = "Observation failed"
				complete = false
				allReady = false
			}
		}
		resourceObs = append(resourceObs, rObs)

		// 2. Preserve rich Deployment-specific projection for apps/v1/Deployment without a duplicate GET.
		if doc.APIVersion != "apps/v1" || doc.Kind != "Deployment" {
			otherKinds++
			continue
		}
		obs := deploymentReadinessObservationDTO{
			APIVersion: doc.APIVersion,
			Kind:       doc.Kind,
			Namespace:  doc.Namespace,
			Name:       doc.Name,
		}
		if gvErr != nil || mappingErr != nil || getErr != nil || liveObj == nil {
			switch {
			case apierrors.IsNotFound(getErr):
				obs.State = "MISSING"
				obs.Reason = "RESOURCE_NOT_FOUND"
			case apierrors.IsForbidden(getErr):
				obs.State = "FORBIDDEN"
				obs.Reason = "ACCESS_DENIED"
				complete = false
			default:
				obs.State = "UNKNOWN"
				obs.Reason = "OBSERVATION_FAILED"
				complete = false
			}
			observations = append(observations, obs)
			continue
		}
		var dep appsv1.Deployment
		if convErr := runtime.DefaultUnstructuredConverter.FromUnstructured(liveObj.Object, &dep); convErr != nil {
			obs.State = "UNKNOWN"
			obs.Reason = "OBSERVATION_FAILED"
			complete = false
			observations = append(observations, obs)
			continue
		}
		obs.State = "PRESENT"
		// Handle HPA-managed Deployments where spec.replicas may be nil (Kubernetes defaults to 1).
		desired := int32(1)
		if dep.Spec.Replicas != nil {
			desired = *dep.Spec.Replicas
		}
		conds := make([]deploymentConditionDTO, 0, len(dep.Status.Conditions))
		availableCond := false
		for _, c := range dep.Status.Conditions {
			conds = append(conds, deploymentConditionDTO{
				Type:   string(c.Type),
				Status: string(c.Status),
				Reason: c.Reason,
			})
			if c.Type == "Available" && c.Status == "True" {
				availableCond = true
			}
		}
		// Properly handle newly created Deployments before deployment-controller populates status.
		assessment := "NOT_AVAILABLE"
		switch {
		case dep.DeletionTimestamp != nil:
			assessment = "TERMINATING"
		case dep.Status.ObservedGeneration == 0 && len(dep.Status.Conditions) == 0:
			assessment = "PENDING_STATUS"
		case dep.Status.ObservedGeneration < dep.Generation:
			assessment = "STALE_GENERATION"
		case desired == 0:
			assessment = "SCALED_TO_ZERO"
		case dep.Status.UpdatedReplicas >= desired && dep.Status.AvailableReplicas >= desired && dep.Status.ReadyReplicas >= desired && availableCond:
			assessment = "AVAILABLE"
		}
		obs.Readiness = &deploymentReadinessDTO{
			UID:                 string(dep.UID),
			ResourceVersion:     dep.ResourceVersion,
			Generation:          dep.Generation,
			ObservedGeneration:  dep.Status.ObservedGeneration,
			DesiredReplicas:     desired,
			Replicas:            dep.Status.Replicas,
			UpdatedReplicas:     dep.Status.UpdatedReplicas,
			ReadyReplicas:       dep.Status.ReadyReplicas,
			AvailableReplicas:   dep.Status.AvailableReplicas,
			UnavailableReplicas: dep.Status.UnavailableReplicas,
			Assessment:          assessment,
			Conditions:          conds,
		}
		observations = append(observations, obs)
	}
	completion := "COMPLETE"
	if !complete {
		completion = "PARTIAL"
		allReady = false
	}
	return okEnvelope(releaseReadinessResult{
		Cluster:        session.clusterInfo(),
		Release:        summarizeV1Release(v1Rel),
		Completion:     completion,
		AllReady:       allReady,
		OtherKindCount: otherKinds,
		Deployments:    observations,
		Resources:      resourceObs,
	})
}

// --- diffReleaseRevisions ---

type diffReleaseRevisionsRequest struct {
	Connection   clusterConnectionInput `json:"connection"`
	Release      releaseRefInput        `json:"release"`
	FromRevision int                    `json:"fromRevision"`
	ToRevision   int                    `json:"toRevision,omitempty"` // 0 means latest
	IncludeYAML  bool                   `json:"includeYaml,omitempty"`
}

type resourceDiffEntryDTO struct {
	APIVersion  string `json:"apiVersion"`
	Kind        string `json:"kind"`
	Namespace   string `json:"namespace"`
	Name        string `json:"name"`
	Action      string `json:"action"` // CREATE | UPDATE | DELETE | NO_CHANGE
	ChangeCount int    `json:"changeCount"`
	FromYAML    string `json:"fromYaml,omitempty"`
	ToYAML      string `json:"toYaml,omitempty"`
}

type diffReleaseRevisionsResult struct {
	Cluster            clusterVersionDTO      `json:"cluster"`
	FromRelease        releaseSummaryDTO      `json:"fromRelease"`
	ToRelease          releaseSummaryDTO      `json:"toRelease"`
	FromManifestSHA256 string                 `json:"fromManifestSha256"`
	ToManifestSHA256   string                 `json:"toManifestSha256"`
	ChartChanged       bool                   `json:"chartChanged"`
	ValuesChanged      bool                   `json:"valuesChanged"`
	Resources          []resourceDiffEntryDTO `json:"resources"`
}

func handleDiffReleaseRevisions(ctx context.Context, raw json.RawMessage) envelope {
	var req diffReleaseRevisionsRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid diffReleaseRevisions request.")
	}
	if err := validateReleaseRef(req.Release); err != nil || req.FromRevision < 1 || req.ToRevision < 0 {
		return fail("INVALID_REQUEST", "Invalid release reference or revision numbers (fromRevision must be >= 1).")
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	_, _ = session.probeVersion()
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	getFrom := action.NewGet(cfg)
	getFrom.Version = req.FromRevision
	fromObj, err := getFrom.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	fromRel, ok := fromObj.(*v1release.Release)
	if !ok || fromRel == nil {
		return fail("INTERNAL_ERROR", "Unexpected release type.")
	}

	getTo := action.NewGet(cfg)
	getTo.Version = req.ToRevision
	toObj, err := getTo.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	toRel, ok := toObj.(*v1release.Release)
	if !ok || toRel == nil {
		return fail("INTERNAL_ERROR", "Unexpected release type.")
	}

	fromDocs, err := parseManifestDocuments(fromRel.Manifest, req.Release.Namespace)
	if err != nil {
		return fail("CLUSTER_ERROR", "Could not parse fromRevision manifest.")
	}
	toDocs, err := parseManifestDocuments(toRel.Manifest, req.Release.Namespace)
	if err != nil {
		return fail("CLUSTER_ERROR", "Could not parse toRevision manifest.")
	}

	oldByKey := map[string]parsedManifestResource{}
	for _, d := range fromDocs {
		oldByKey[d.identityKey()] = d
	}
	newByKey := map[string]parsedManifestResource{}
	entries := make([]resourceDiffEntryDTO, 0, len(fromDocs)+len(toDocs))
	totalYAML := 0
	marshalProj := func(doc parsedManifestResource) (string, error) {
		if !req.IncludeYAML {
			return "", nil
		}
		b, err := syaml.Marshal(stableObjectProjection(doc.Object))
		if err != nil {
			return "", err
		}
		if totalYAML+len(b) > maxManifestSize {
			return "", errors.New("output limit")
		}
		totalYAML += len(b)
		return string(b), nil
	}

	for _, d := range toDocs {
		key := d.identityKey()
		newByKey[key] = d
		if prev, exists := oldByKey[key]; !exists {
			toY, err := marshalProj(d)
			if err != nil {
				return fail("OUTPUT_LIMIT", "Revision diff YAML exceeds 8 MiB limit.")
			}
			entries = append(entries, resourceDiffEntryDTO{
				APIVersion:  d.APIVersion,
				Kind:        d.Kind,
				Namespace:   d.Namespace,
				Name:        d.Name,
				Action:      "CREATE",
				ChangeCount: 1,
				ToYAML:      toY,
			})
		} else {
			changes := diffObjectFieldCount(stableObjectProjection(prev.Object), stableObjectProjection(d.Object))
			actionName := "NO_CHANGE"
			if changes > 0 {
				actionName = "UPDATE"
			}
			fromY, err := marshalProj(prev)
			if err != nil {
				return fail("OUTPUT_LIMIT", "Revision diff YAML exceeds 8 MiB limit.")
			}
			toY, err := marshalProj(d)
			if err != nil {
				return fail("OUTPUT_LIMIT", "Revision diff YAML exceeds 8 MiB limit.")
			}
			entries = append(entries, resourceDiffEntryDTO{
				APIVersion:  d.APIVersion,
				Kind:        d.Kind,
				Namespace:   d.Namespace,
				Name:        d.Name,
				Action:      actionName,
				ChangeCount: changes,
				FromYAML:    fromY,
				ToYAML:      toY,
			})
		}
	}
	for _, d := range fromDocs {
		if _, stillPresent := newByKey[d.identityKey()]; !stillPresent {
			fromY, err := marshalProj(d)
			if err != nil {
				return fail("OUTPUT_LIMIT", "Revision diff YAML exceeds 8 MiB limit.")
			}
			entries = append(entries, resourceDiffEntryDTO{
				APIVersion:  d.APIVersion,
				Kind:        d.Kind,
				Namespace:   d.Namespace,
				Name:        d.Name,
				Action:      "DELETE",
				ChangeCount: 1,
				FromYAML:    fromY,
			})
		}
	}

	fromSum := summarizeV1Release(fromRel)
	toSum := summarizeV1Release(toRel)
	chartChanged := fromSum.ChartName != toSum.ChartName ||
		fromSum.ChartVersion != toSum.ChartVersion ||
		fromSum.AppVersion != toSum.AppVersion
	fromValsRaw, _ := json.Marshal(fromRel.Config)
	toValsRaw, _ := json.Marshal(toRel.Config)
	valuesChanged := string(fromValsRaw) != string(toValsRaw)

	return okEnvelope(diffReleaseRevisionsResult{
		Cluster:            session.clusterInfo(),
		FromRelease:        fromSum,
		ToRelease:          toSum,
		FromManifestSHA256: sha256Hex([]byte(fromRel.Manifest)),
		ToManifestSHA256:   sha256Hex([]byte(toRel.Manifest)),
		ChartChanged:       chartChanged,
		ValuesChanged:      valuesChanged,
		Resources:          entries,
	})
}
