// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"strings"

	"helm.sh/helm/v4/pkg/action"
	"helm.sh/helm/v4/pkg/chart/common"
	chartutil "helm.sh/helm/v4/pkg/chart/common/util"
	v2util "helm.sh/helm/v4/pkg/chart/v2/util"
	"helm.sh/helm/v4/pkg/kube"
	"helm.sh/helm/v4/pkg/postrenderer"
	v1release "helm.sh/helm/v4/pkg/release/v1"
	"helm.sh/helm/v4/pkg/storage/driver"
	apierrors "k8s.io/apimachinery/pkg/api/errors"
	apimeta "k8s.io/apimachinery/pkg/api/meta"
	metav1 "k8s.io/apimachinery/pkg/apis/meta/v1"
	"k8s.io/apimachinery/pkg/runtime/schema"
	"k8s.io/apimachinery/pkg/types"
	"k8s.io/client-go/dynamic"
)

func parseWaitStrategy(raw string) (kube.WaitStrategy, error) {
	switch strings.ToUpper(strings.TrimSpace(raw)) {
	case "", "HOOK_ONLY":
		return kube.HookOnlyStrategy, nil
	case "LEGACY":
		return kube.LegacyStrategy, nil
	case "WATCHER":
		return kube.StatusWatcherStrategy, nil
	default:
		return "", errors.New("unsupported waitStrategy")
	}
}

func parseDryRunStrategy(raw string) (action.DryRunStrategy, error) {
	switch strings.ToUpper(strings.TrimSpace(raw)) {
	case "", "NONE":
		return action.DryRunNone, nil
	case "CLIENT":
		return action.DryRunClient, nil
	case "SERVER":
		return action.DryRunServer, nil
	default:
		return "", errors.New("unsupported dryRunStrategy")
	}
}

func parseDeletionPropagation(raw string) (string, error) {
	switch strings.ToUpper(strings.TrimSpace(raw)) {
	case "", "BACKGROUND":
		return "background", nil
	case "FOREGROUND":
		return "foreground", nil
	case "ORPHAN":
		return "orphan", nil
	default:
		return "", errors.New("unsupported deletionPropagation")
	}
}

type appliedResourceDTO struct {
	APIVersion string `json:"apiVersion"`
	Kind       string `json:"kind"`
	Namespace  string `json:"namespace"`
	Name       string `json:"name"`
	UID        string `json:"uid,omitempty"`
}

func collectLiveIdentities(ctx context.Context, session *clusterSession, cfg *action.Configuration, docs []parsedManifestResource) []appliedResourceDTO {
	out := make([]appliedResourceDTO, 0, len(docs))
	dyn, dynErr := session.dynamicClient()
	mapper, mapErr := cfg.RESTClientGetter.ToRESTMapper()
	for _, doc := range docs {
		item := appliedResourceDTO{
			APIVersion: doc.APIVersion,
			Kind:       doc.Kind,
			Namespace:  doc.Namespace,
			Name:       doc.Name,
		}
		if dynErr == nil && mapErr == nil {
			if gv, err := schema.ParseGroupVersion(doc.APIVersion); err == nil {
				if mapping, err := mapper.RESTMapping(schema.GroupKind{Group: gv.Group, Kind: doc.Kind}, gv.Version); err == nil {
					var obj interface{ GetUID() types.UID }
					if mapping.Scope.Name() == "namespace" {
						if u, e := dyn.Resource(mapping.Resource).Namespace(doc.Namespace).Get(ctx, doc.Name, metav1.GetOptions{}); e == nil && u != nil {
							obj = u
						}
					} else {
						if u, e := dyn.Resource(mapping.Resource).Get(ctx, doc.Name, metav1.GetOptions{}); e == nil && u != nil {
							obj = u
						}
					}
					if obj != nil {
						item.UID = string(obj.GetUID())
					}
				}
			}
		}
		out = append(out, item)
	}
	slices.SortFunc(out, func(a, b appliedResourceDTO) int {
		for _, pair := range [][2]string{{a.APIVersion, b.APIVersion}, {a.Kind, b.Kind}, {a.Namespace, b.Namespace}, {a.Name, b.Name}} {
			if c := strings.Compare(pair[0], pair[1]); c != 0 {
				return c
			}
		}
		return 0
	})
	return out
}

// --- install ---

type installRequest struct {
	Connection               clusterConnectionInput `json:"connection"`
	Release                  releaseRefInput        `json:"release"`
	Chart                    chartInput             `json:"chart"`
	Values                   *valuesInput           `json:"values,omitempty"`
	CreateNamespace          bool                   `json:"createNamespace,omitempty"`
	Replace                  bool                   `json:"replace,omitempty"`
	GenerateName             bool                   `json:"generateName,omitempty"`
	NameTemplate             string                 `json:"nameTemplate,omitempty"`
	ServerSideApply          *bool                  `json:"serverSideApply,omitempty"`
	ForceConflicts           bool                   `json:"forceConflicts,omitempty"`
	ForceReplace             bool                   `json:"forceReplace,omitempty"`
	TakeOwnership            bool                   `json:"takeOwnership,omitempty"`
	DisableHooks             bool                   `json:"disableHooks,omitempty"`
	SkipCRDs                 bool                   `json:"skipCrds,omitempty"`
	SubNotes                 bool                   `json:"subNotes,omitempty"`
	EnableDNS                bool                   `json:"enableDns,omitempty"`
	SkipSchemaValidation     bool                   `json:"skipSchemaValidation,omitempty"`
	DisableOpenAPIValidation bool                   `json:"disableOpenApiValidation,omitempty"`
	RollbackOnFailure        bool                   `json:"rollbackOnFailure,omitempty"`
	WaitStrategy             string                 `json:"waitStrategy,omitempty"`
	WaitForJobs              bool                   `json:"waitForJobs,omitempty"`
	Description              string                 `json:"description,omitempty"`
	Labels                   map[string]string      `json:"labels,omitempty"`
	DryRunStrategy           string                 `json:"dryRunStrategy,omitempty"`
	PostRenderer             *postRendererSpec      `json:"postRenderer,omitempty"`
	Guardrails               *guardrailPolicy       `json:"guardrails,omitempty"`
}

type installResult struct {
	Cluster        clusterVersionDTO    `json:"cluster"`
	Release        releaseSummaryDTO    `json:"release"`
	ChartSHA256    string               `json:"chartSha256,omitempty"`
	ManifestSHA256 string               `json:"manifestSha256"`
	Resources      []appliedResourceDTO `json:"resources"`
}

func handleInstall(ctx context.Context, raw json.RawMessage) envelope {
	var req installRequest
	if err := strictDecode(raw, &req); err != nil {
		return failMutation("INVALID_REQUEST", "Invalid install request.", false, 0, "", nil)
	}
	if len(req.Release.Namespace) == 0 || len(req.Release.Namespace) > 63 || !namespacePattern.MatchString(req.Release.Namespace) {
		return failMutation("INVALID_REQUEST", "invalid namespace", false, 0, "", map[string]string{"field": "namespace"})
	}
	if req.GenerateName || req.NameTemplate != "" {
		if req.Release.Name != "" {
			return failMutation("INVALID_REQUEST", "Cannot specify both an explicit release name and generateName/nameTemplate.", false, 0, "", map[string]string{"field": "release.name"})
		}
	} else if err := validateReleaseRef(req.Release); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", nil)
	}
	waitStrat, err := parseWaitStrategy(req.WaitStrategy)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "waitStrategy"})
	}
	dryRunStrat, err := parseDryRunStrategy(req.DryRunStrategy)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "dryRunStrategy"})
	}
	pr, prStrat, err := newDeclarativePostRenderer(req.PostRenderer)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "postRenderer"})
	}
	captured, err := loadHelmChart(ctx, req.Chart)
	if err != nil {
		e := chartErrorEnvelope(err)
		return failMutation(e.Error.Code, e.Error.Message, false, 0, "", e.Error.Details)
	}
	vals, err := resolveValues(req.Values)
	if err != nil {
		e := chartErrorEnvelope(err)
		return failMutation(e.Error.Code, e.Error.Message, false, 0, "", e.Error.Details)
	}
	readOnly := dryRunStrat != action.DryRunNone
	session, err := openClusterSession(ctx, req.Connection, readOnly)
	if err != nil {
		return classifyClusterError(nil, err, true)
	}
	defer session.close()

	clusterVer, err := session.probeVersion()
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	if req.Guardrails != nil && req.Guardrails.RequireSupportedKubeVersion && clusterVer.Compatibility != "WITHIN_SUPPORTED_RANGE" {
		return failMutation("INCOMPATIBLE_KUBERNETES_VERSION", "Cluster version is outside the Helm 4.3.x supported range (1.34-1.37) required by guardrails.", false, 0, "", map[string]string{"serverVersion": clusterVer.ServerVersion})
	}

	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, true)
	}

	releaseName := req.Release.Name
	if req.GenerateName || req.NameTemplate != "" {
		nameHelper := action.NewInstall(cfg)
		nameHelper.GenerateName = req.GenerateName
		nameHelper.NameTemplate = req.NameTemplate
		generated, _, gerr := nameHelper.NameAndChart([]string{captured.Chart.Name()})
		if gerr != nil || v2util.ValidateReleaseName(generated) != nil {
			return failMutation("INVALID_REQUEST", "Failed to generate a valid release name.", false, 0, "", map[string]string{"field": "nameTemplate"})
		}
		releaseName = generated
	}

	// Optional pre-flight guardrail check using an isolated action.Configuration
	// because Helm's Install with DryRunClient replaces cfg.KubeClient and cfg.Releases in place.
	if req.Guardrails != nil {
		preCfg, perr := session.actionConfig(req.Release.Namespace)
		if perr != nil {
			return classifyClusterError(session, perr, true)
		}
		pre := action.NewInstall(preCfg)
		pre.Namespace = req.Release.Namespace
		pre.ReleaseName = releaseName
		// Match live cluster capabilities seen by the real install (unless explicitly CLIENT dry-run).
		if dryRunStrat == action.DryRunClient {
			pre.DryRunStrategy = action.DryRunClient
		} else {
			pre.DryRunStrategy = action.DryRunServer
		}
		// Do not silently suppress hooks or CRDs during preflight, otherwise disallowHooks /
		// testHookPolicy=REJECT / disallowCrds fail to detect them before real execution.
		pre.DisableHooks = req.DisableHooks
		pre.SkipCRDs = req.SkipCRDs
		pre.SkipSchemaValidation = req.SkipSchemaValidation
		pre.EnableDNS = req.EnableDNS
		pre.SubNotes = req.SubNotes
		if pr != nil {
			pre.PostRenderer = pr
			pre.PostRenderStrategy = prStrat
		}
		pre.DisableOpenAPIValidation = true
		preRes, perr := pre.RunWithContext(session.ctx, captured.Chart, vals)
		if perr != nil {
			var statusErr *apierrors.StatusError
			if errors.As(perr, &statusErr) || errors.Is(perr, context.Canceled) || errors.Is(perr, context.DeadlineExceeded) {
				return classifyClusterError(session, perr, true)
			}
			return failMutation("POLICY_VIOLATION", "Guardrail preflight render failed.", false, 0, "", extractTemplateErrorLocation(perr))
		}
		if v1Pre, ok := preRes.(*v1release.Release); ok {
			hasCRDs := len(captured.Chart.CRDObjects()) > 0
			if _, gerr := checkGuardrailManifest(req.Guardrails, v1Pre.Manifest, req.Release.Namespace, len(v1Pre.Hooks) > 0, hasCRDs); gerr != nil {
				return failMutation("POLICY_VIOLATION", gerr.Error(), false, 0, "", nil)
			}
		}
	}

	act := action.NewInstall(cfg)
	act.Namespace = req.Release.Namespace
	act.ReleaseName = releaseName
	act.CreateNamespace = req.CreateNamespace
	act.Replace = req.Replace
	if req.ServerSideApply != nil {
		act.ServerSideApply = *req.ServerSideApply
	}
	act.ForceConflicts = req.ForceConflicts
	act.ForceReplace = req.ForceReplace
	act.TakeOwnership = req.TakeOwnership
	act.DisableHooks = req.DisableHooks
	act.SkipCRDs = req.SkipCRDs
	act.SubNotes = req.SubNotes
	act.EnableDNS = req.EnableDNS
	act.SkipSchemaValidation = req.SkipSchemaValidation
	act.DisableOpenAPIValidation = req.DisableOpenAPIValidation
	act.RollbackOnFailure = req.RollbackOnFailure
	act.WaitStrategy = waitStrat
	act.WaitForJobs = req.WaitForJobs
	act.Timeout = session.timeout
	act.Description = req.Description
	act.Labels = cloneStringMap(req.Labels)
	act.DryRunStrategy = dryRunStrat
	if pr != nil {
		act.PostRenderer = pr
		act.PostRenderStrategy = prStrat
	}
	if req.Guardrails != nil && req.Guardrails.TestHookPolicy == "STORE_ONLY_TEST_HOOKS" {
		act.DisableHooks = true
	}
	if req.Guardrails != nil {
		// Enforce guardrails during render (before CreateNamespace / replaceRelease)
		// AND inside guardedStorageDriver.Create (before release persistence).
		var innerPR postrenderer.PostRenderer
		var declPR *declarativePostRenderer
		skipHooks := false
		strat := action.PostRenderStrategyCombined
		if pr != nil {
			if prStrat == action.PostRenderStrategyNoHooks {
				// Route the full document stream through guardrailPostRenderer so hooks are
				// validated BEFORE CreateNamespace / replaceRelease, while declarative
				// transformations still skip hooks (matching NO_HOOKS semantics).
				declPR = pr
				skipHooks = true
				strat = action.PostRenderStrategyCombined
			} else {
				innerPR = pr
				strat = prStrat
			}
		}
		act.PostRenderer = &guardrailPostRenderer{
			inner:       innerPR,
			declarative: declPR,
			skipHooks:   skipHooks,
			namespace:   req.Release.Namespace,
			hasCRDs:     len(captured.Chart.CRDObjects()) > 0,
			guardrails:  req.Guardrails,
		}
		act.PostRenderStrategy = strat
		cfg.Releases.Driver = &guardedStorageDriver{
			inner:       cfg.Releases.Driver,
			namespace:   req.Release.Namespace,
			releaseName: releaseName,
			hasCRDs:     len(captured.Chart.CRDObjects()) > 0,
			guardrails:  req.Guardrails,
			hasPrior:    false,
		}
	}

	// Drain official Helm Install worker cleanly with WithoutCancel while the
	// underlying audited transport enforces session.ctx (deadline + helm_sdk_cancel).
	res, err := act.RunWithContext(context.WithoutCancel(session.ctx), captured.Chart, vals)
	if err != nil {
		var gae *guardrailAbortError
		if errors.As(err, &gae) {
			return failMutation(gae.code, gae.message, session.mutationAttempted.Load(), 0, "", gae.details)
		}
		return classifyClusterError(session, err, true)
	}
	v1Rel, ok := res.(*v1release.Release)
	if !ok || v1Rel == nil {
		return failMutation("INTERNAL_ERROR", "Unexpected Helm release result.", session.mutationAttempted.Load(), 0, "", nil)
	}
	docs, _ := parseManifestDocuments(v1Rel.Manifest, req.Release.Namespace)
	var resources []appliedResourceDTO
	if dryRunStrat == action.DryRunNone {
		resources = collectLiveIdentities(session.ctx, session, cfg, docs)
	} else {
		resources = make([]appliedResourceDTO, 0, len(docs))
		for _, d := range docs {
			resources = append(resources, appliedResourceDTO{APIVersion: d.APIVersion, Kind: d.Kind, Namespace: d.Namespace, Name: d.Name})
		}
	}
	return okEnvelope(installResult{
		Cluster:        session.clusterInfo(),
		Release:        summarizeV1Release(v1Rel),
		ChartSHA256:    captured.ArchiveSHA,
		ManifestSHA256: sha256Hex([]byte(v1Rel.Manifest)),
		Resources:      resources,
	})
}

// --- upgrade ---

type upgradeRequest struct {
	Connection               clusterConnectionInput `json:"connection"`
	Release                  releaseRefInput        `json:"release"`
	Chart                    chartInput             `json:"chart"`
	Values                   *valuesInput           `json:"values,omitempty"`
	InstallIfMissing         bool                   `json:"installIfMissing,omitempty"`
	CreateNamespace          bool                   `json:"createNamespace,omitempty"`
	ValuesPolicy             string                 `json:"valuesPolicy,omitempty"`    // DEFAULT | RESET | REUSE | RESET_THEN_REUSE
	ServerSideApply          string                 `json:"serverSideApply,omitempty"` // AUTO | TRUE | FALSE
	ForceConflicts           bool                   `json:"forceConflicts,omitempty"`
	ForceReplace             bool                   `json:"forceReplace,omitempty"`
	TakeOwnership            bool                   `json:"takeOwnership,omitempty"`
	DisableHooks             bool                   `json:"disableHooks,omitempty"`
	SkipCRDs                 bool                   `json:"skipCrds,omitempty"`
	SubNotes                 bool                   `json:"subNotes,omitempty"`
	EnableDNS                bool                   `json:"enableDns,omitempty"`
	SkipSchemaValidation     bool                   `json:"skipSchemaValidation,omitempty"`
	DisableOpenAPIValidation bool                   `json:"disableOpenApiValidation,omitempty"`
	CleanupOnFail            bool                   `json:"cleanupOnFail,omitempty"`
	RollbackOnFailure        bool                   `json:"rollbackOnFailure,omitempty"`
	MaxHistory               int                    `json:"maxHistory,omitempty"`
	WaitStrategy             string                 `json:"waitStrategy,omitempty"`
	WaitForJobs              bool                   `json:"waitForJobs,omitempty"`
	Description              string                 `json:"description,omitempty"`
	Labels                   map[string]string      `json:"labels,omitempty"`
	DryRunStrategy           string                 `json:"dryRunStrategy,omitempty"`
	PostRenderer             *postRendererSpec      `json:"postRenderer,omitempty"`
	Guardrails               *guardrailPolicy       `json:"guardrails,omitempty"`
}

type upgradeResult struct {
	Cluster         clusterVersionDTO    `json:"cluster"`
	PreviousRelease *releaseSummaryDTO   `json:"previousRelease,omitempty"`
	Release         releaseSummaryDTO    `json:"release"`
	ChartSHA256     string               `json:"chartSha256,omitempty"`
	ManifestSHA256  string               `json:"manifestSha256"`
	Resources       []appliedResourceDTO `json:"resources"`
}

func normalizeSSAMode(raw string) (string, error) {
	switch strings.ToUpper(strings.TrimSpace(raw)) {
	case "", "AUTO":
		return "auto", nil
	case "TRUE", "SERVER_SIDE":
		return "true", nil
	case "FALSE", "CLIENT_SIDE":
		return "false", nil
	default:
		return "", errors.New("unsupported serverSideApply mode")
	}
}

func handleUpgrade(ctx context.Context, raw json.RawMessage) envelope {
	var req upgradeRequest
	if err := strictDecode(raw, &req); err != nil {
		return failMutation("INVALID_REQUEST", "Invalid upgrade request.", false, 0, "", nil)
	}
	return executeUpgrade(ctx, req, "", nil)
}

func executeUpgrade(ctx context.Context, req upgradeRequest, ssaFieldManager string, approved *approvedPlanBinding) envelope {
	if err := validateReleaseRef(req.Release); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", nil)
	}
	waitStrat, err := parseWaitStrategy(req.WaitStrategy)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "waitStrategy"})
	}
	dryRunStrat, err := parseDryRunStrategy(req.DryRunStrategy)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "dryRunStrategy"})
	}
	ssaMode, err := normalizeSSAMode(req.ServerSideApply)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "serverSideApply"})
	}
	pr, prStrat, err := newDeclarativePostRenderer(req.PostRenderer)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "postRenderer"})
	}
	captured, err := loadHelmChart(ctx, req.Chart)
	if err != nil {
		e := chartErrorEnvelope(err)
		return failMutation(e.Error.Code, e.Error.Message, false, 0, "", e.Error.Details)
	}
	vals, err := resolveValues(req.Values)
	if err != nil {
		e := chartErrorEnvelope(err)
		return failMutation(e.Error.Code, e.Error.Message, false, 0, "", e.Error.Details)
	}

	readOnly := dryRunStrat != action.DryRunNone
	session, err := openClusterSession(ctx, req.Connection, readOnly)
	if err != nil {
		return classifyClusterError(nil, err, true)
	}
	session.ssaFieldManager = ssaFieldManager
	defer session.close()

	clusterVer, err := session.probeVersion()
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	if req.Guardrails != nil && req.Guardrails.RequireSupportedKubeVersion && clusterVer.Compatibility != "WITHIN_SUPPORTED_RANGE" {
		return failMutation("INCOMPATIBLE_KUBERNETES_VERSION", "Cluster version is outside Helm 4.3.x supported range required by guardrails.", false, 0, "", map[string]string{"serverVersion": clusterVer.ServerVersion})
	}

	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, true)
	}

	// Read current release revision (if present) for previousRelease receipt, --install fallback, and optional guardrails.
	var prior *v1release.Release
	getAct := action.NewGet(cfg)
	if cur, gerr := getAct.Run(req.Release.Name); gerr == nil {
		if v1Cur, ok := cur.(*v1release.Release); ok {
			prior = v1Cur
		}
	} else if req.InstallIfMissing && errors.Is(gerr, driver.ErrReleaseNotFound) {
		// Delegate cleanly to official Install when explicitly requested via installIfMissing.
		installPayload := installRequest{
			Connection:               req.Connection,
			Release:                  req.Release,
			Chart:                    req.Chart,
			Values:                   req.Values,
			CreateNamespace:          req.CreateNamespace,
			ForceConflicts:           req.ForceConflicts,
			ForceReplace:             req.ForceReplace,
			TakeOwnership:            req.TakeOwnership,
			DisableHooks:             req.DisableHooks,
			SkipCRDs:                 req.SkipCRDs,
			SubNotes:                 req.SubNotes,
			EnableDNS:                req.EnableDNS,
			SkipSchemaValidation:     req.SkipSchemaValidation,
			DisableOpenAPIValidation: req.DisableOpenAPIValidation,
			RollbackOnFailure:        req.RollbackOnFailure,
			WaitStrategy:             req.WaitStrategy,
			WaitForJobs:              req.WaitForJobs,
			Description:              req.Description,
			Labels:                   req.Labels,
			DryRunStrategy:           req.DryRunStrategy,
			PostRenderer:             req.PostRenderer,
			Guardrails:               req.Guardrails,
		}
		if ssaMode == "true" {
			t := true
			installPayload.ServerSideApply = &t
		} else if ssaMode == "false" {
			f := false
			installPayload.ServerSideApply = &f
		}
		rawInstall, _ := json.Marshal(installPayload)
		insEnv := handleInstall(ctx, rawInstall)
		if !insEnv.OK {
			return insEnv
		}
		insRes := insEnv.Result.(installResult)
		return okEnvelope(upgradeResult{
			Cluster:        insRes.Cluster,
			Release:        insRes.Release,
			ChartSHA256:    insRes.ChartSHA256,
			ManifestSHA256: insRes.ManifestSHA256,
			Resources:      insRes.Resources,
		})
	} else {
		return classifyClusterError(session, gerr, true)
	}

	// Optional Guardrail checks before any cluster mutation.
	var priorDocs []parsedManifestResource
	if req.Guardrails != nil {
		if req.Guardrails.ExpectedLatestRevision > 0 && prior.Version != req.Guardrails.ExpectedLatestRevision {
			return failMutation("REVISION_CONFLICT", fmt.Sprintf("Expected latest revision %d, found %d.", req.Guardrails.ExpectedLatestRevision, prior.Version), false, 0, "", nil)
		}
		if req.Guardrails.ExpectedManifestSHA256 != "" && sha256Hex([]byte(prior.Manifest)) != req.Guardrails.ExpectedManifestSHA256 {
			return failMutation("POLICY_VIOLATION", "Stored release manifest digest did not match expectedManifestSha256.", false, 0, "", nil)
		}
		if req.Guardrails.RequireHelmOwnership && req.TakeOwnership {
			return failMutation("POLICY_VIOLATION", "Cannot combine requireHelmOwnership with takeOwnership.", false, 0, "", nil)
		}
		var perrParse error
		priorDocs, perrParse = parseManifestDocuments(prior.Manifest, req.Release.Namespace)
		if perrParse != nil {
			return failMutation("POLICY_VIOLATION", "Could not parse existing release manifest.", false, 0, "", nil)
		}
		preCfg, perr := session.actionConfig(req.Release.Namespace)
		if perr != nil {
			return classifyClusterError(session, perr, true)
		}
		pre := action.NewUpgrade(preCfg)
		pre.Namespace = req.Release.Namespace
		if dryRunStrat == action.DryRunClient {
			pre.DryRunStrategy = action.DryRunClient
		} else {
			pre.DryRunStrategy = action.DryRunServer
		}
		pre.DisableOpenAPIValidation = true
		pre.DisableHooks = req.DisableHooks
		pre.SkipCRDs = req.SkipCRDs
		pre.SkipSchemaValidation = req.SkipSchemaValidation
		pre.SubNotes = req.SubNotes
		pre.EnableDNS = req.EnableDNS
		if pr != nil {
			pre.PostRenderer = pr
			pre.PostRenderStrategy = prStrat
		}
		applyValuesPolicy(pre, req.ValuesPolicy)
		preRes, perr := pre.RunWithContext(session.ctx, req.Release.Name, captured.Chart, vals)
		if perr != nil {
			var statusErr *apierrors.StatusError
			if errors.As(perr, &statusErr) || errors.Is(perr, context.Canceled) || errors.Is(perr, context.DeadlineExceeded) {
				return classifyClusterError(session, perr, true)
			}
			return failMutation("POLICY_VIOLATION", "Guardrail upgrade preflight failed.", false, 0, "", extractTemplateErrorLocation(perr))
		}
		if v1Pre, ok := preRes.(*v1release.Release); ok {
			nextDocs, gerr := checkGuardrailManifest(req.Guardrails, v1Pre.Manifest, req.Release.Namespace, len(v1Pre.Hooks) > 0, len(captured.Chart.CRDObjects()) > 0)
			if gerr != nil {
				return failMutation("POLICY_VIOLATION", gerr.Error(), false, 0, "", nil)
			}
			if req.Guardrails.RequireSameResourceSet {
				if err := checkSameResourceSet(priorDocs, nextDocs); err != nil {
					return failMutation("POLICY_VIOLATION", err.Error(), false, 0, "", nil)
				}
			}
			if req.Guardrails.RequireHelmOwnership {
				dyn, dynErr := session.dynamicClient()
				if dynErr != nil {
					return classifyClusterError(session, dynErr, true)
				}
				mapper, mapErr := preCfg.RESTClientGetter.ToRESTMapper()
				if mapErr != nil {
					return classifyClusterError(session, mapErr, true)
				}
				if oerr := checkHelmOwnershipOnObjects(session.ctx, dyn, mapper, nextDocs, req.Release.Name, req.Release.Namespace); oerr != nil {
					var pve *policyViolationError
					if errors.As(oerr, &pve) {
						return failMutation("POLICY_VIOLATION", pve.Error(), false, 0, "", nil)
					}
					return classifyClusterError(session, oerr, true)
				}
			}
		}
	}

	act := action.NewUpgrade(cfg)
	act.Namespace = req.Release.Namespace
	applyValuesPolicy(act, req.ValuesPolicy)
	act.ServerSideApply = ssaMode
	act.ForceConflicts = req.ForceConflicts
	act.ForceReplace = req.ForceReplace
	act.TakeOwnership = req.TakeOwnership
	act.DisableHooks = req.DisableHooks
	act.SkipCRDs = req.SkipCRDs
	act.SubNotes = req.SubNotes
	act.EnableDNS = req.EnableDNS
	act.SkipSchemaValidation = req.SkipSchemaValidation
	act.DisableOpenAPIValidation = req.DisableOpenAPIValidation
	act.CleanupOnFail = req.CleanupOnFail
	act.RollbackOnFailure = req.RollbackOnFailure
	if req.MaxHistory > 0 && req.Guardrails == nil && approved == nil {
		act.MaxHistory = req.MaxHistory
	}
	act.WaitStrategy = waitStrat
	act.WaitForJobs = req.WaitForJobs
	act.Timeout = session.timeout
	act.Description = req.Description
	act.Labels = cloneStringMap(req.Labels)
	act.DryRunStrategy = dryRunStrat
	if pr != nil {
		act.PostRenderer = pr
		act.PostRenderStrategy = prStrat
	}
	if req.Guardrails != nil && req.Guardrails.TestHookPolicy == "STORE_ONLY_TEST_HOOKS" {
		act.DisableHooks = true
	}
	if req.Guardrails != nil || approved != nil {
		// Leave act.MaxHistory=0 so Helm's Storage.Create does not DELETE old
		// revisions before guardedStorageDriver.Create finishes validation.
		guardDrv := &guardedStorageDriver{
			inner:       cfg.Releases.Driver,
			namespace:   req.Release.Namespace,
			releaseName: req.Release.Name,
			hasCRDs:     len(captured.Chart.CRDObjects()) > 0,
			guardrails:  req.Guardrails,
			hasPrior:    true,
			priorDocs:   priorDocs,
			approved:    approved,
			maxHistory:  req.MaxHistory,
		}
		if req.Guardrails != nil && req.Guardrails.RequireHelmOwnership {
			guardDrv.checkOwner = func(nextDocs []parsedManifestResource) error {
				dyn, dynErr := session.dynamicClient()
				if dynErr != nil {
					return dynErr
				}
				mapper, mapErr := cfg.RESTClientGetter.ToRESTMapper()
				if mapErr != nil {
					return mapErr
				}
				return checkHelmOwnershipOnObjects(session.ctx, dyn, mapper, nextDocs, req.Release.Name, req.Release.Namespace)
			}
		}
		cfg.Releases.Driver = guardDrv
	}

	res, err := act.RunWithContext(context.WithoutCancel(session.ctx), req.Release.Name, captured.Chart, vals)
	if err != nil {
		var gae *guardrailAbortError
		if errors.As(err, &gae) {
			return failMutation(gae.code, gae.message, session.mutationAttempted.Load(), 0, "", gae.details)
		}
		return classifyClusterError(session, err, true)
	}
	v1Rel, ok := res.(*v1release.Release)
	if !ok || v1Rel == nil {
		return failMutation("INTERNAL_ERROR", "Unexpected Helm release result.", session.mutationAttempted.Load(), 0, "", nil)
	}
	docs, _ := parseManifestDocuments(v1Rel.Manifest, req.Release.Namespace)
	var resources []appliedResourceDTO
	if dryRunStrat == action.DryRunNone {
		resources = collectLiveIdentities(session.ctx, session, cfg, docs)
	} else {
		resources = make([]appliedResourceDTO, 0, len(docs))
		for _, d := range docs {
			resources = append(resources, appliedResourceDTO{APIVersion: d.APIVersion, Kind: d.Kind, Namespace: d.Namespace, Name: d.Name})
		}
	}
	prevSummary := summarizeV1Release(prior)
	return okEnvelope(upgradeResult{
		Cluster:         session.clusterInfo(),
		PreviousRelease: &prevSummary,
		Release:         summarizeV1Release(v1Rel),
		ChartSHA256:     captured.ArchiveSHA,
		ManifestSHA256:  sha256Hex([]byte(v1Rel.Manifest)),
		Resources:       resources,
	})
}

func applyValuesPolicy(act *action.Upgrade, policy string) {
	switch strings.ToUpper(strings.TrimSpace(policy)) {
	case "RESET":
		act.ResetValues = true
	case "REUSE":
		act.ReuseValues = true
	case "RESET_THEN_REUSE":
		act.ResetThenReuseValues = true
	}
}

// --- rollback ---

type rollbackRequest struct {
	Connection      clusterConnectionInput `json:"connection"`
	Release         releaseRefInput        `json:"release"`
	TargetRevision  int                    `json:"targetRevision"`
	ServerSideApply string                 `json:"serverSideApply,omitempty"`
	ForceConflicts  bool                   `json:"forceConflicts,omitempty"`
	ForceReplace    bool                   `json:"forceReplace,omitempty"`
	CleanupOnFail   bool                   `json:"cleanupOnFail,omitempty"`
	DisableHooks    bool                   `json:"disableHooks,omitempty"`
	MaxHistory      int                    `json:"maxHistory,omitempty"`
	WaitStrategy    string                 `json:"waitStrategy,omitempty"`
	WaitForJobs     bool                   `json:"waitForJobs,omitempty"`
	Description     string                 `json:"description,omitempty"`
	DryRunStrategy  string                 `json:"dryRunStrategy,omitempty"`
	Guardrails      *guardrailPolicy       `json:"guardrails,omitempty"`
}

type rollbackResult struct {
	Cluster         clusterVersionDTO    `json:"cluster"`
	TargetRevision  int                  `json:"targetRevision"`
	PreviousRelease releaseSummaryDTO    `json:"previousRelease"`
	Release         releaseSummaryDTO    `json:"release"`
	ManifestSHA256  string               `json:"manifestSha256"`
	Resources       []appliedResourceDTO `json:"resources"`
}

func handleRollback(ctx context.Context, raw json.RawMessage) envelope {
	var req rollbackRequest
	if err := strictDecode(raw, &req); err != nil {
		return failMutation("INVALID_REQUEST", "Invalid rollback request.", false, 0, "", nil)
	}
	if err := validateReleaseRef(req.Release); err != nil || req.TargetRevision < 0 {
		return failMutation("INVALID_REQUEST", "Invalid release reference or targetRevision.", false, 0, "", nil)
	}
	waitStrat, err := parseWaitStrategy(req.WaitStrategy)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "waitStrategy"})
	}
	dryRunStrat, err := parseDryRunStrategy(req.DryRunStrategy)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "dryRunStrategy"})
	}
	ssaMode, err := normalizeSSAMode(req.ServerSideApply)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "serverSideApply"})
	}
	readOnly := dryRunStrat != action.DryRunNone
	session, err := openClusterSession(ctx, req.Connection, readOnly)
	if err != nil {
		return classifyClusterError(nil, err, true)
	}
	defer session.close()

	clusterVer, err := session.probeVersion()
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	if req.Guardrails != nil && req.Guardrails.RequireSupportedKubeVersion && clusterVer.Compatibility != "WITHIN_SUPPORTED_RANGE" {
		return failMutation("INCOMPATIBLE_KUBERNETES_VERSION", "Cluster version is outside Helm 4.3.x supported range required by guardrails.", false, 0, "", nil)
	}
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	getLatest := action.NewGet(cfg)
	curObj, err := getLatest.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	prior := curObj.(*v1release.Release)
	targetRev := req.TargetRevision
	if targetRev == 0 {
		targetRev = prior.Version - 1
	}
	if targetRev < 1 {
		return failMutation("INVALID_REQUEST", "No prior revision available to roll back to.", false, 0, "", nil)
	}
	getTarget := action.NewGet(cfg)
	getTarget.Version = targetRev
	targetObj, err := getTarget.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	targetRel := targetObj.(*v1release.Release)

	if req.Guardrails != nil {
		if req.Guardrails.ExpectedLatestRevision > 0 && prior.Version != req.Guardrails.ExpectedLatestRevision {
			return failMutation("REVISION_CONFLICT", fmt.Sprintf("Expected latest revision %d, found %d.", req.Guardrails.ExpectedLatestRevision, prior.Version), false, 0, "", nil)
		}
		if req.Guardrails.ExpectedTargetManifestSHA256 != "" && sha256Hex([]byte(targetRel.Manifest)) != req.Guardrails.ExpectedTargetManifestSHA256 {
			return failMutation("POLICY_VIOLATION", "Target historical manifest digest did not match expectedTargetManifestSha256.", false, 0, "", nil)
		}
		priorDocs, _ := parseManifestDocuments(prior.Manifest, req.Release.Namespace)
		targetDocs, gerr := checkGuardrailManifest(req.Guardrails, targetRel.Manifest, req.Release.Namespace, len(targetRel.Hooks) > 0, false)
		if gerr != nil {
			return failMutation("POLICY_VIOLATION", gerr.Error(), false, 0, "", nil)
		}
		if req.Guardrails.RequireSameResourceSet {
			if err := checkSameResourceSet(priorDocs, targetDocs); err != nil {
				return failMutation("POLICY_VIOLATION", err.Error(), false, 0, "", nil)
			}
		}
	}

	act := action.NewRollback(cfg)
	act.Version = targetRev
	act.ServerSideApply = ssaMode
	act.ForceConflicts = req.ForceConflicts
	act.ForceReplace = req.ForceReplace
	act.CleanupOnFail = req.CleanupOnFail
	act.DisableHooks = req.DisableHooks
	if req.MaxHistory > 0 {
		act.MaxHistory = req.MaxHistory
	}
	act.WaitStrategy = waitStrat
	act.WaitForJobs = req.WaitForJobs
	act.Timeout = session.timeout
	act.Description = req.Description
	act.DryRunStrategy = dryRunStrat

	if err := act.Run(req.Release.Name); err != nil {
		return classifyClusterError(session, err, true)
	}
	latest := prior
	if dryRunStrat == action.DryRunNone {
		if afterObj, err := action.NewGet(cfg).Run(req.Release.Name); err == nil {
			if v1After, ok := afterObj.(*v1release.Release); ok {
				latest = v1After
			}
		}
	}
	docs, _ := parseManifestDocuments(targetRel.Manifest, req.Release.Namespace)
	var resources []appliedResourceDTO
	if dryRunStrat == action.DryRunNone {
		resources = collectLiveIdentities(session.ctx, session, cfg, docs)
	}
	return okEnvelope(rollbackResult{
		Cluster:         session.clusterInfo(),
		TargetRevision:  targetRev,
		PreviousRelease: summarizeV1Release(prior),
		Release:         summarizeV1Release(latest),
		ManifestSHA256:  sha256Hex([]byte(targetRel.Manifest)),
		Resources:       resources,
	})
}

// --- uninstall ---

type uninstallRequest struct {
	Connection          clusterConnectionInput `json:"connection"`
	Release             releaseRefInput        `json:"release"`
	KeepHistory         bool                   `json:"keepHistory,omitempty"`
	IgnoreNotFound      bool                   `json:"ignoreNotFound,omitempty"`
	DisableHooks        bool                   `json:"disableHooks,omitempty"`
	DeletionPropagation string                 `json:"deletionPropagation,omitempty"` // BACKGROUND | FOREGROUND | ORPHAN
	WaitStrategy        string                 `json:"waitStrategy,omitempty"`
	Description         string                 `json:"description,omitempty"`
	DryRun              bool                   `json:"dryRun,omitempty"`
	Guardrails          *guardrailPolicy       `json:"guardrails,omitempty"`
}

type uninstallResult struct {
	Cluster     clusterVersionDTO  `json:"cluster"`
	Release     *releaseSummaryDTO `json:"release,omitempty"`
	KeepHistory bool               `json:"keepHistory"`
	Info        string             `json:"info,omitempty"`
}

func handleUninstall(ctx context.Context, raw json.RawMessage) envelope {
	var req uninstallRequest
	if err := strictDecode(raw, &req); err != nil {
		return failMutation("INVALID_REQUEST", "Invalid uninstall request.", false, 0, "", nil)
	}
	if err := validateReleaseRef(req.Release); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", nil)
	}
	prop, err := parseDeletionPropagation(req.DeletionPropagation)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "deletionPropagation"})
	}
	waitStrat, err := parseWaitStrategy(req.WaitStrategy)
	if err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "waitStrategy"})
	}
	session, err := openClusterSession(ctx, req.Connection, req.DryRun)
	if err != nil {
		return classifyClusterError(nil, err, true)
	}
	defer session.close()

	clusterVer, err := session.probeVersion()
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	if req.Guardrails != nil && req.Guardrails.RequireSupportedKubeVersion && clusterVer.Compatibility != "WITHIN_SUPPORTED_RANGE" {
		return failMutation("INCOMPATIBLE_KUBERNETES_VERSION", "Cluster version is outside Helm 4.3.x supported range required by guardrails.", false, 0, "", nil)
	}
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	if req.Guardrails != nil {
		curObj, err := action.NewGet(cfg).Run(req.Release.Name)
		if err != nil {
			return classifyClusterError(session, err, true)
		}
		prior := curObj.(*v1release.Release)
		if req.Guardrails.ExpectedLatestRevision > 0 && prior.Version != req.Guardrails.ExpectedLatestRevision {
			return failMutation("REVISION_CONFLICT", fmt.Sprintf("Expected latest revision %d, found %d.", req.Guardrails.ExpectedLatestRevision, prior.Version), false, 0, "", nil)
		}
		if req.Guardrails.ExpectedManifestSHA256 != "" && sha256Hex([]byte(prior.Manifest)) != req.Guardrails.ExpectedManifestSHA256 {
			return failMutation("POLICY_VIOLATION", "Stored manifest digest did not match expectedManifestSha256.", false, 0, "", nil)
		}
		if _, gerr := checkGuardrailManifest(req.Guardrails, prior.Manifest, req.Release.Namespace, len(prior.Hooks) > 0, false); gerr != nil {
			return failMutation("POLICY_VIOLATION", gerr.Error(), false, 0, "", nil)
		}
	}

	act := action.NewUninstall(cfg)
	act.KeepHistory = req.KeepHistory
	act.IgnoreNotFound = req.IgnoreNotFound
	act.DisableHooks = req.DisableHooks
	act.DeletionPropagation = prop
	act.WaitStrategy = waitStrat
	act.Timeout = session.timeout
	act.Description = req.Description
	act.DryRun = req.DryRun

	res, err := act.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	out := uninstallResult{
		Cluster:     session.clusterInfo(),
		KeepHistory: req.KeepHistory,
	}
	if res != nil {
		out.Info = res.Info
		if v1Rel, ok := res.Release.(*v1release.Release); ok && v1Rel != nil {
			sum := summarizeV1Release(v1Rel)
			out.Release = &sum
		}
	}
	return okEnvelope(out)
}

// --- testRelease ---

type testReleaseRequest struct {
	Connection  clusterConnectionInput `json:"connection"`
	Release     releaseRefInput        `json:"release"`
	Filters     map[string][]string    `json:"filters,omitempty"`
	CaptureLogs bool                   `json:"captureLogs,omitempty"`
	Guardrails  *guardrailPolicy       `json:"guardrails,omitempty"`
}

type testHookResultDTO struct {
	Name   string `json:"name"`
	Kind   string `json:"kind"`
	Phase  string `json:"phase"`
	Weight int    `json:"weight"`
}

type testReleaseResult struct {
	Cluster clusterVersionDTO   `json:"cluster"`
	Release releaseSummaryDTO   `json:"release"`
	Outcome string              `json:"outcome"` // PASSED | FAILED | NO_TESTS
	Hooks   []testHookResultDTO `json:"hooks"`
	Logs    string              `json:"logs,omitempty"`
}

func handleTestRelease(ctx context.Context, raw json.RawMessage) envelope {
	var req testReleaseRequest
	if err := strictDecode(raw, &req); err != nil {
		return failMutation("INVALID_REQUEST", "Invalid testRelease request.", false, 0, "", nil)
	}
	if err := validateReleaseRef(req.Release); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", nil)
	}
	session, err := openClusterSession(ctx, req.Connection, false)
	if err != nil {
		return classifyClusterError(nil, err, true)
	}
	defer session.close()

	clusterVer, err := session.probeVersion()
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, true)
	}
	if req.Guardrails != nil {
		if req.Guardrails.RequireSupportedKubeVersion && clusterVer.Compatibility != "WITHIN_SUPPORTED_RANGE" {
			return failMutation("INCOMPATIBLE_KUBERNETES_VERSION", "Cluster version outside guardrail range.", false, 0, "", nil)
		}
		if curObj, err := action.NewGet(cfg).Run(req.Release.Name); err == nil {
			if prior, ok := curObj.(*v1release.Release); ok && req.Guardrails.ExpectedLatestRevision > 0 && prior.Version != req.Guardrails.ExpectedLatestRevision {
				return failMutation("REVISION_CONFLICT", "Release revision did not match expectedLatestRevision.", false, 0, "", nil)
			}
		} else {
			return classifyClusterError(session, err, true)
		}
	}

	act := action.NewReleaseTesting(cfg)
	act.Namespace = req.Release.Namespace
	act.Timeout = session.timeout
	act.Filters = req.Filters

	relObj, shutdownFn, runErr := act.Run(req.Release.Name)
	if shutdownFn != nil {
		defer shutdownFn()
	}
	v1Rel, _ := relObj.(*v1release.Release)
	if v1Rel == nil && runErr != nil {
		return classifyClusterError(session, runErr, true)
	}

	var logs string
	if req.CaptureLogs && v1Rel != nil {
		var buf bytes.Buffer
		_ = act.GetPodLogs(&buf, v1Rel)
		if buf.Len() > 1<<20 {
			logs = buf.String()[:1<<20]
		} else {
			logs = buf.String()
		}
	}

	hookDTOs := []testHookResultDTO{}
	testCount := 0
	anyFailed := false
	if v1Rel != nil {
		for _, h := range v1Rel.Hooks {
			if h == nil {
				continue
			}
			isTest := false
			for _, ev := range h.Events {
				if ev == v1release.HookTest {
					isTest = true
					break
				}
			}
			if !isTest {
				continue
			}
			testCount++
			if h.LastRun.Phase == v1release.HookPhaseFailed {
				anyFailed = true
			}
			hookDTOs = append(hookDTOs, testHookResultDTO{
				Name:   h.Name,
				Kind:   h.Kind,
				Phase:  string(h.LastRun.Phase),
				Weight: h.Weight,
			})
		}
	}
	outcome := "PASSED"
	switch {
	case testCount == 0 && runErr == nil:
		outcome = "NO_TESTS"
	case anyFailed || runErr != nil:
		outcome = "FAILED"
	}
	return okEnvelope(testReleaseResult{
		Cluster: session.clusterInfo(),
		Release: summarizeV1Release(v1Rel),
		Outcome: outcome,
		Hooks:   hookDTOs,
		Logs:    logs,
	})
}

// --- Previews (offline, Helm cluster preview, and real K8s ?dryRun=All SSA preview/upgrade) ---

type previewResourceDTO struct {
	APIVersion  string `json:"apiVersion"`
	Kind        string `json:"kind"`
	Namespace   string `json:"namespace"`
	Name        string `json:"name"`
	Action      string `json:"action"` // CREATE | UPDATE | DELETE | NO_CHANGE
	UID         string `json:"uid,omitempty"`
	Generation  int64  `json:"generation,omitempty"`
	ChangeCount int    `json:"changeCount,omitempty"`
}

type previewResultDTO struct {
	Mode                   string               `json:"mode"` // OFFLINE_RENDER | HELM_CLUSTER_PREVIEW | SERVER_DRY_RUN
	Namespace              string               `json:"namespace"`
	ReleaseName            string               `json:"releaseName"`
	PreviousRevision       int                  `json:"previousRevision,omitempty"`
	PlannedRevision        int                  `json:"plannedRevision,omitempty"`
	PreviousManifestSHA256 string               `json:"previousManifestSha256,omitempty"`
	ManifestSHA256         string               `json:"manifestSha256"`
	ChartSHA256            string               `json:"chartSha256,omitempty"`
	PlanSHA256             string               `json:"planSha256,omitempty"`
	Cluster                *clusterVersionDTO   `json:"cluster,omitempty"`
	Resources              []previewResourceDTO `json:"resources"`
}

type previewInstallRequest struct {
	Mode         string                  `json:"mode"` // OFFLINE_RENDER | HELM_CLUSTER_PREVIEW | SERVER_DRY_RUN
	Connection   *clusterConnectionInput `json:"connection,omitempty"`
	Release      releaseRefInput         `json:"release"`
	Chart        chartInput              `json:"chart"`
	Values       *valuesInput            `json:"values,omitempty"`
	PostRenderer *postRendererSpec       `json:"postRenderer,omitempty"`
	Guardrails   *guardrailPolicy        `json:"guardrails,omitempty"`
}

func handlePreviewInstall(ctx context.Context, raw json.RawMessage) envelope {
	var req previewInstallRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid previewInstall request.")
	}
	if err := validateReleaseRef(req.Release); err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	mode := strings.ToUpper(req.Mode)
	if mode == "" {
		mode = "OFFLINE_RENDER"
	}
	pr, prStrat, err := newDeclarativePostRenderer(req.PostRenderer)
	if err != nil {
		return failDetails("INVALID_REQUEST", err.Error(), map[string]string{"field": "postRenderer"})
	}
	captured, err := loadHelmChart(ctx, req.Chart)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	vals, err := resolveValues(req.Values)
	if err != nil {
		return chartErrorEnvelope(err)
	}

	if mode == "OFFLINE_RENDER" {
		if err := v2util.ProcessDependencies(captured.Chart, vals); err != nil {
			return fail("CHART_INVALID", "Failed to process vendored dependencies.")
		}
		caps := common.DefaultCapabilities.Copy()
		if v := helmVersion(); v != "" {
			caps.HelmVersion.Version = v
		}
		renderVals, err := chartutil.ToRenderValues(captured.Chart, vals, common.ReleaseOptions{
			Name: req.Release.Name, Namespace: req.Release.Namespace, IsInstall: true, Revision: 1,
		}, caps)
		if err != nil {
			return fail("INVALID_VALUES", "Could not prepare chart values.")
		}
		cfg := new(action.Configuration)
		cfg.Capabilities = caps
		act := action.NewInstall(cfg)
		act.Namespace = req.Release.Namespace
		act.ReleaseName = req.Release.Name
		act.DryRunStrategy = action.DryRunClient
		act.DisableHooks = true
		act.DisableOpenAPIValidation = true
		if pr != nil {
			act.PostRenderer = pr
			act.PostRenderStrategy = prStrat
		}
		_ = renderVals
		relObj, err := act.RunWithContext(ctx, captured.Chart, vals)
		if err != nil {
			return failDetails("RENDER_ERROR", "Offline install preview failed.", extractTemplateErrorLocation(err))
		}
		v1Rel := relObj.(*v1release.Release)
		docs, gerr := checkGuardrailManifest(req.Guardrails, v1Rel.Manifest, req.Release.Namespace, len(v1Rel.Hooks) > 0, len(captured.Chart.CRDObjects()) > 0)
		if gerr != nil {
			return fail("POLICY_VIOLATION", gerr.Error())
		}
		resources := make([]previewResourceDTO, 0, len(docs))
		for _, d := range docs {
			resources = append(resources, previewResourceDTO{APIVersion: d.APIVersion, Kind: d.Kind, Namespace: d.Namespace, Name: d.Name, Action: "CREATE"})
		}
		return okEnvelope(previewResultDTO{
			Mode:            mode,
			Namespace:       req.Release.Namespace,
			ReleaseName:     req.Release.Name,
			PlannedRevision: 1,
			ManifestSHA256:  sha256Hex([]byte(v1Rel.Manifest)),
			ChartSHA256:     captured.ArchiveSHA,
			Resources:       resources,
		})
	}

	if req.Connection == nil {
		return fail("INVALID_REQUEST", "Cluster connection is required for cluster preview modes.")
	}
	session, err := openClusterSession(ctx, *req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	if _, err := session.probeVersion(); err != nil {
		return classifyClusterError(session, err, false)
	}
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	act := action.NewInstall(cfg)
	act.Namespace = req.Release.Namespace
	act.ReleaseName = req.Release.Name
	act.DryRunStrategy = action.DryRunServer
	act.DisableOpenAPIValidation = true
	if pr != nil {
		act.PostRenderer = pr
		act.PostRenderStrategy = prStrat
	}
	relObj, err := act.RunWithContext(session.ctx, captured.Chart, vals)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	v1Rel := relObj.(*v1release.Release)
	docs, gerr := checkGuardrailManifest(req.Guardrails, v1Rel.Manifest, req.Release.Namespace, len(v1Rel.Hooks) > 0, len(captured.Chart.CRDObjects()) > 0)
	if gerr != nil {
		return fail("POLICY_VIOLATION", gerr.Error())
	}
	if mode == "SERVER_DRY_RUN" {
		if err := runServerDryRunCreate(session.ctx, session, cfg, docs); err != nil {
			return classifyClusterError(session, err, false)
		}
	}
	resources := make([]previewResourceDTO, 0, len(docs))
	for _, d := range docs {
		resources = append(resources, previewResourceDTO{APIVersion: d.APIVersion, Kind: d.Kind, Namespace: d.Namespace, Name: d.Name, Action: "CREATE"})
	}
	clusterInfo := session.clusterInfo()
	return okEnvelope(previewResultDTO{
		Mode:            mode,
		Namespace:       req.Release.Namespace,
		ReleaseName:     req.Release.Name,
		PlannedRevision: 1,
		ManifestSHA256:  sha256Hex([]byte(v1Rel.Manifest)),
		ChartSHA256:     captured.ArchiveSHA,
		Cluster:         &clusterInfo,
		Resources:       resources,
	})
}

func runServerDryRunCreate(ctx context.Context, session *clusterSession, cfg *action.Configuration, docs []parsedManifestResource) error {
	dyn, err := session.dynamicClient()
	if err != nil {
		return err
	}
	mapper, err := cfg.RESTClientGetter.ToRESTMapper()
	if err != nil {
		return err
	}
	opts := metav1.CreateOptions{DryRun: []string{metav1.DryRunAll}}
	for _, doc := range docs {
		gv, err := schema.ParseGroupVersion(doc.APIVersion)
		if err != nil {
			return err
		}
		mapping, err := mapper.RESTMapping(schema.GroupKind{Group: gv.Group, Kind: doc.Kind}, gv.Version)
		if err != nil {
			return err
		}
		if mapping.Scope.Name() == "namespace" {
			_, err = dyn.Resource(mapping.Resource).Namespace(doc.Namespace).Create(ctx, doc.Object, opts)
		} else {
			_, err = dyn.Resource(mapping.Resource).Create(ctx, doc.Object, opts)
		}
		if err != nil {
			return err
		}
	}
	return nil
}

type previewUpgradeRequest struct {
	Connection   clusterConnectionInput `json:"connection"`
	Release      releaseRefInput        `json:"release"`
	Chart        chartInput             `json:"chart"`
	Values       *valuesInput           `json:"values,omitempty"`
	ValuesPolicy string                 `json:"valuesPolicy,omitempty"`
	PostRenderer *postRendererSpec      `json:"postRenderer,omitempty"`
	Guardrails   *guardrailPolicy       `json:"guardrails,omitempty"`
}

func handlePreviewUpgrade(ctx context.Context, raw json.RawMessage) envelope {
	var req previewUpgradeRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid previewUpgrade request.")
	}
	if err := validateReleaseRef(req.Release); err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	pr, prStrat, err := newDeclarativePostRenderer(req.PostRenderer)
	if err != nil {
		return failDetails("INVALID_REQUEST", err.Error(), map[string]string{"field": "postRenderer"})
	}
	captured, err := loadHelmChart(ctx, req.Chart)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	vals, err := resolveValues(req.Values)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	if _, err := session.probeVersion(); err != nil {
		return classifyClusterError(session, err, false)
	}
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	curObj, err := action.NewGet(cfg).Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	prior := curObj.(*v1release.Release)
	act := action.NewUpgrade(cfg)
	act.Namespace = req.Release.Namespace
	act.DryRunStrategy = action.DryRunServer
	act.DisableOpenAPIValidation = true
	if pr != nil {
		act.PostRenderer = pr
		act.PostRenderStrategy = prStrat
	}
	applyValuesPolicy(act, req.ValuesPolicy)
	nextObj, err := act.RunWithContext(session.ctx, req.Release.Name, captured.Chart, vals)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	nextRel := nextObj.(*v1release.Release)
	priorDocs, _ := parseManifestDocuments(prior.Manifest, req.Release.Namespace)
	nextDocs, gerr := checkGuardrailManifest(req.Guardrails, nextRel.Manifest, req.Release.Namespace, len(nextRel.Hooks) > 0, len(captured.Chart.CRDObjects()) > 0)
	if gerr != nil {
		return fail("POLICY_VIOLATION", gerr.Error())
	}
	resources := planDiffPreview(priorDocs, nextDocs)
	clusterInfo := session.clusterInfo()
	return okEnvelope(previewResultDTO{
		Mode:                   "HELM_CLUSTER_PREVIEW",
		Namespace:              req.Release.Namespace,
		ReleaseName:            req.Release.Name,
		PreviousRevision:       prior.Version,
		PlannedRevision:        prior.Version + 1,
		PreviousManifestSHA256: sha256Hex([]byte(prior.Manifest)),
		ManifestSHA256:         sha256Hex([]byte(nextRel.Manifest)),
		ChartSHA256:            captured.ArchiveSHA,
		Cluster:                &clusterInfo,
		Resources:              resources,
	})
}

func planDiffPreview(priorDocs, nextDocs []parsedManifestResource) []previewResourceDTO {
	oldByKey := map[string]parsedManifestResource{}
	for _, d := range priorDocs {
		oldByKey[d.identityKey()] = d
	}
	newByKey := map[string]parsedManifestResource{}
	var out []previewResourceDTO
	for _, d := range nextDocs {
		key := d.identityKey()
		newByKey[key] = d
		if prev, exists := oldByKey[key]; !exists {
			out = append(out, previewResourceDTO{APIVersion: d.APIVersion, Kind: d.Kind, Namespace: d.Namespace, Name: d.Name, Action: "CREATE", ChangeCount: 1})
		} else {
			changes := diffObjectFieldCount(stableObjectProjection(prev.Object), stableObjectProjection(d.Object))
			actionName := "NO_CHANGE"
			if changes > 0 {
				actionName = "UPDATE"
			}
			out = append(out, previewResourceDTO{APIVersion: d.APIVersion, Kind: d.Kind, Namespace: d.Namespace, Name: d.Name, Action: actionName, ChangeCount: changes})
		}
	}
	for _, d := range priorDocs {
		if _, stillPresent := newByKey[d.identityKey()]; !stillPresent {
			out = append(out, previewResourceDTO{APIVersion: d.APIVersion, Kind: d.Kind, Namespace: d.Namespace, Name: d.Name, Action: "DELETE", ChangeCount: 1})
		}
	}
	return out
}

type previewRollbackRequest struct {
	Connection     clusterConnectionInput `json:"connection"`
	Release        releaseRefInput        `json:"release"`
	TargetRevision int                    `json:"targetRevision"`
	Guardrails     *guardrailPolicy       `json:"guardrails,omitempty"`
}

func handlePreviewRollback(ctx context.Context, raw json.RawMessage) envelope {
	var req previewRollbackRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid previewRollback request.")
	}
	if err := validateReleaseRef(req.Release); err != nil || req.TargetRevision < 0 {
		return fail("INVALID_REQUEST", "Invalid release reference or targetRevision.")
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	if _, err := session.probeVersion(); err != nil {
		return classifyClusterError(session, err, false)
	}
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	curObj, err := action.NewGet(cfg).Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	prior := curObj.(*v1release.Release)
	targetRev := req.TargetRevision
	if targetRev == 0 {
		targetRev = prior.Version - 1
	}
	gt := action.NewGet(cfg)
	gt.Version = targetRev
	targetObj, err := gt.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	target := targetObj.(*v1release.Release)
	priorDocs, _ := parseManifestDocuments(prior.Manifest, req.Release.Namespace)
	targetDocs, gerr := checkGuardrailManifest(req.Guardrails, target.Manifest, req.Release.Namespace, len(target.Hooks) > 0, false)
	if gerr != nil {
		return fail("POLICY_VIOLATION", gerr.Error())
	}
	clusterInfo := session.clusterInfo()
	return okEnvelope(previewResultDTO{
		Mode:                   "HELM_CLUSTER_PREVIEW",
		Namespace:              req.Release.Namespace,
		ReleaseName:            req.Release.Name,
		PreviousRevision:       prior.Version,
		PlannedRevision:        prior.Version + 1,
		PreviousManifestSHA256: sha256Hex([]byte(prior.Manifest)),
		ManifestSHA256:         sha256Hex([]byte(target.Manifest)),
		Cluster:                &clusterInfo,
		Resources:              planDiffPreview(priorDocs, targetDocs),
	})
}

type previewUninstallRequest struct {
	Connection clusterConnectionInput `json:"connection"`
	Release    releaseRefInput        `json:"release"`
	Guardrails *guardrailPolicy       `json:"guardrails,omitempty"`
}

func handlePreviewUninstall(ctx context.Context, raw json.RawMessage) envelope {
	var req previewUninstallRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid previewUninstall request.")
	}
	if err := validateReleaseRef(req.Release); err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false)
	}
	defer session.close()

	if _, err := session.probeVersion(); err != nil {
		return classifyClusterError(session, err, false)
	}
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	curObj, err := action.NewGet(cfg).Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	prior := curObj.(*v1release.Release)
	docs, gerr := checkGuardrailManifest(req.Guardrails, prior.Manifest, req.Release.Namespace, len(prior.Hooks) > 0, false)
	if gerr != nil {
		return fail("POLICY_VIOLATION", gerr.Error())
	}
	resources := make([]previewResourceDTO, 0, len(docs))
	for _, d := range docs {
		resources = append(resources, previewResourceDTO{APIVersion: d.APIVersion, Kind: d.Kind, Namespace: d.Namespace, Name: d.Name, Action: "DELETE", ChangeCount: 1})
	}
	clusterInfo := session.clusterInfo()
	return okEnvelope(previewResultDTO{
		Mode:                   "HELM_CLUSTER_PREVIEW",
		Namespace:              req.Release.Namespace,
		ReleaseName:            req.Release.Name,
		PreviousRevision:       prior.Version,
		PreviousManifestSHA256: sha256Hex([]byte(prior.Manifest)),
		ManifestSHA256:         sha256Hex([]byte(prior.Manifest)),
		Cluster:                &clusterInfo,
		Resources:              resources,
	})
}

// --- Server-Side Apply Admission Dry-Run Preview & Plan-Pinned Execution ---

type ssaPreviewRequest struct {
	Connection               clusterConnectionInput `json:"connection"`
	Release                  releaseRefInput        `json:"release"`
	Chart                    chartInput             `json:"chart"`
	Values                   *valuesInput           `json:"values,omitempty"`
	ValuesPolicy             string                 `json:"valuesPolicy,omitempty"`
	FieldManager             string                 `json:"fieldManager,omitempty"`
	ForceConflicts           bool                   `json:"forceConflicts,omitempty"`
	DisableOpenAPIValidation bool                   `json:"disableOpenApiValidation,omitempty"`
	PostRenderer             *postRendererSpec      `json:"postRenderer,omitempty"`
	Guardrails               *guardrailPolicy       `json:"guardrails,omitempty"`
}

func handlePreviewServerSideUpgrade(ctx context.Context, raw json.RawMessage) envelope {
	env, _ := previewServerSideUpgradeInternal(ctx, raw)
	return env
}

func previewServerSideUpgradeInternal(ctx context.Context, raw json.RawMessage) (envelope, string) {
	var req ssaPreviewRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid previewServerSideUpgrade request."), ""
	}
	if err := validateReleaseRef(req.Release); err != nil {
		return fail("INVALID_REQUEST", err.Error()), ""
	}
	pr, prStrat, err := newDeclarativePostRenderer(req.PostRenderer)
	if err != nil {
		return failDetails("INVALID_REQUEST", err.Error(), map[string]string{"field": "postRenderer"}), ""
	}
	fieldMgr := req.FieldManager
	if fieldMgr == "" {
		fieldMgr = "helm"
	}
	captured, err := loadHelmChart(ctx, req.Chart)
	if err != nil {
		return chartErrorEnvelope(err), ""
	}
	vals, err := resolveValues(req.Values)
	if err != nil {
		return chartErrorEnvelope(err), ""
	}
	session, err := openClusterSession(ctx, req.Connection, true)
	if err != nil {
		return classifyClusterError(nil, err, false), ""
	}
	defer session.close()

	if _, err := session.probeVersion(); err != nil {
		return classifyClusterError(session, err, false), ""
	}
	cfg, err := session.actionConfig(req.Release.Namespace)
	if err != nil {
		return classifyClusterError(session, err, false), ""
	}
	curObj, err := action.NewGet(cfg).Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false), ""
	}
	prior := curObj.(*v1release.Release)
	act := action.NewUpgrade(cfg)
	act.Namespace = req.Release.Namespace
	act.DryRunStrategy = action.DryRunServer
	act.ServerSideApply = "true"
	act.DisableOpenAPIValidation = true
	if pr != nil {
		act.PostRenderer = pr
		act.PostRenderStrategy = prStrat
	}
	applyValuesPolicy(act, req.ValuesPolicy)
	nextObj, err := act.RunWithContext(session.ctx, req.Release.Name, captured.Chart, vals)
	if err != nil {
		return classifyClusterError(session, err, false), ""
	}
	nextRel := nextObj.(*v1release.Release)
	docs, gerr := checkGuardrailManifest(req.Guardrails, nextRel.Manifest, req.Release.Namespace, len(nextRel.Hooks) > 0, len(captured.Chart.CRDObjects()) > 0)
	if gerr != nil {
		return fail("POLICY_VIOLATION", gerr.Error()), ""
	}

	// Execute real Kubernetes SSA PATCH with dryRun=All and pin plan to UID + Generation
	// (NOT status-volatile resourceVersion!) or absent CREATE intent for new objects.
	dyn, err := session.dynamicClient()
	if err != nil {
		return classifyClusterError(session, err, false), ""
	}
	mapper, err := cfg.RESTClientGetter.ToRESTMapper()
	if err != nil {
		return classifyClusterError(session, err, false), ""
	}
	if req.Guardrails != nil && req.Guardrails.RequireHelmOwnership {
		if oerr := checkHelmOwnershipOnObjects(session.ctx, dyn, mapper, docs, req.Release.Name, req.Release.Namespace); oerr != nil {
			var pve *policyViolationError
			if errors.As(oerr, &pve) {
				return fail("POLICY_VIOLATION", pve.Error()), ""
			}
			return classifyClusterError(session, oerr, false), ""
		}
	}
	resources, pins, err := runSSADryRunPatches(session.ctx, dyn, mapper, docs, fieldMgr, req.ForceConflicts)
	if err != nil {
		return classifyClusterError(session, err, false), ""
	}
	prevSHA := sha256Hex([]byte(prior.Manifest))
	nextSHA := sha256Hex([]byte(nextRel.Manifest))
	valuesSHA := computeValuesDigest(vals)
	hooksSHA := computeHooksDigest(nextRel.Hooks)
	planSHA := computeStablePlanFingerprint(
		req.Release.Namespace,
		req.Release.Name,
		prior.Version,
		prevSHA,
		nextSHA,
		captured.ArchiveSHA,
		valuesSHA,
		hooksSHA,
		fieldMgr,
		req.ForceConflicts,
		pins,
	)
	clusterInfo := session.clusterInfo()

	return okEnvelope(previewResultDTO{
		Mode:                   "SERVER_DRY_RUN",
		Namespace:              req.Release.Namespace,
		ReleaseName:            req.Release.Name,
		PreviousRevision:       prior.Version,
		PlannedRevision:        prior.Version + 1,
		PreviousManifestSHA256: prevSHA,
		ManifestSHA256:         nextSHA,
		ChartSHA256:            captured.ArchiveSHA,
		PlanSHA256:             planSHA,
		Cluster:                &clusterInfo,
		Resources:              resources,
	}), hooksSHA
}

func runSSADryRunPatches(ctx context.Context, dyn dynamic.Interface, mapper apimeta.RESTMapper, docs []parsedManifestResource, fieldMgr string, force bool) ([]previewResourceDTO, []planPinResource, error) {
	resources := make([]previewResourceDTO, 0, len(docs))
	pins := make([]planPinResource, 0, len(docs))
	opts := metav1.PatchOptions{
		FieldManager: fieldMgr,
		Force:        &force,
		DryRun:       []string{metav1.DryRunAll},
	}
	for _, doc := range docs {
		gv, err := schema.ParseGroupVersion(doc.APIVersion)
		if err != nil {
			return nil, nil, err
		}
		mapping, err := mapper.RESTMapping(schema.GroupKind{Group: gv.Group, Kind: doc.Kind}, gv.Version)
		if err != nil {
			return nil, nil, err
		}
		body, err := json.Marshal(doc.Object.Object)
		if err != nil {
			return nil, nil, err
		}
		var exists bool
		if mapping.Scope.Name() == "namespace" {
			_, getErr := dyn.Resource(mapping.Resource).Namespace(doc.Namespace).Get(ctx, doc.Name, metav1.GetOptions{})
			if getErr == nil {
				exists = true
			} else if !apierrors.IsNotFound(getErr) {
				return nil, nil, getErr
			}
		} else {
			_, getErr := dyn.Resource(mapping.Resource).Get(ctx, doc.Name, metav1.GetOptions{})
			if getErr == nil {
				exists = true
			} else if !apierrors.IsNotFound(getErr) {
				return nil, nil, getErr
			}
		}
		var patched interface {
			GetUID() types.UID
			GetGeneration() int64
		}
		if mapping.Scope.Name() == "namespace" {
			u, err := dyn.Resource(mapping.Resource).Namespace(doc.Namespace).Patch(ctx, doc.Name, types.ApplyPatchType, body, opts)
			if err != nil {
				return nil, nil, err
			}
			patched = u
		} else {
			u, err := dyn.Resource(mapping.Resource).Patch(ctx, doc.Name, types.ApplyPatchType, body, opts)
			if err != nil {
				return nil, nil, err
			}
			patched = u
		}
		if !exists {
			resources = append(resources, previewResourceDTO{
				APIVersion:  doc.APIVersion,
				Kind:        doc.Kind,
				Namespace:   doc.Namespace,
				Name:        doc.Name,
				Action:      "CREATE",
				ChangeCount: 1,
			})
			pins = append(pins, planPinResource{
				APIVersion: doc.APIVersion,
				Kind:       doc.Kind,
				Namespace:  doc.Namespace,
				Name:       doc.Name,
				Action:     "CREATE",
				Absent:     true,
			})
			continue
		}
		uid := string(patched.GetUID())
		gen := patched.GetGeneration()
		resources = append(resources, previewResourceDTO{
			APIVersion:  doc.APIVersion,
			Kind:        doc.Kind,
			Namespace:   doc.Namespace,
			Name:        doc.Name,
			Action:      "UPDATE",
			UID:         uid,
			Generation:  gen,
			ChangeCount: 1,
		})
		pins = append(pins, planPinResource{
			APIVersion: doc.APIVersion,
			Kind:       doc.Kind,
			Namespace:  doc.Namespace,
			Name:       doc.Name,
			Action:     "UPDATE",
			UID:        uid,
			Generation: gen,
		})
	}
	slices.SortFunc(pins, func(a, b planPinResource) int {
		for _, pair := range [][2]string{{a.APIVersion, b.APIVersion}, {a.Kind, b.Kind}, {a.Namespace, b.Namespace}, {a.Name, b.Name}} {
			if c := strings.Compare(pair[0], pair[1]); c != 0 {
				return c
			}
		}
		return 0
	})
	return resources, pins, nil
}

type ssaUpgradeRequest struct {
	Preview         ssaPreviewRequest `json:"preview"`
	ExpectedPlanSHA string            `json:"expectedPlanSha256"`
	WaitStrategy    string            `json:"waitStrategy,omitempty"`
	WaitForJobs     bool              `json:"waitForJobs,omitempty"`
	MaxHistory      int               `json:"maxHistory,omitempty"`
	Description     string            `json:"description,omitempty"`
	Labels          map[string]string `json:"labels,omitempty"`
}

type ssaUpgradeResult struct {
	Cluster         clusterVersionDTO    `json:"cluster"`
	PreviousRelease releaseSummaryDTO    `json:"previousRelease"`
	Release         releaseSummaryDTO    `json:"release"`
	PlanSHA256      string               `json:"planSha256"`
	ManifestSHA256  string               `json:"manifestSha256"`
	ChartSHA256     string               `json:"chartSha256,omitempty"`
	FieldManager    string               `json:"fieldManager"`
	Resources       []appliedResourceDTO `json:"resources"`
}

func handleUpgradeServerSide(ctx context.Context, raw json.RawMessage) envelope {
	var req ssaUpgradeRequest
	if err := strictDecode(raw, &req); err != nil {
		return failMutation("INVALID_REQUEST", "Invalid upgradeServerSide request.", false, 0, "", nil)
	}
	if !sha256Pattern.MatchString(req.ExpectedPlanSHA) {
		return failMutation("INVALID_REQUEST", "expectedPlanSha256 must be a lowercase 64-char SHA-256 hex string.", false, 0, "", map[string]string{"field": "expectedPlanSha256"})
	}
	if _, err := parseWaitStrategy(req.WaitStrategy); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "waitStrategy"})
	}
	// Re-establish the SSA admission plan before any persistent write.
	previewRaw, _ := json.Marshal(req.Preview)
	previewEnv, previewHooksSHA := previewServerSideUpgradeInternal(ctx, previewRaw)
	if !previewEnv.OK {
		return failMutation(previewEnv.Error.Code, previewEnv.Error.Message, false, previewEnv.Error.HTTPStatus, previewEnv.Error.K8sReason, previewEnv.Error.Details)
	}
	preview := previewEnv.Result.(previewResultDTO)
	if preview.PlanSHA256 != req.ExpectedPlanSHA {
		return failMutation("PLAN_STALE", "Current server-side apply plan digest no longer matches approved expectedPlanSha256.", false, 0, "", map[string]string{
			"expectedPlanSha256": req.ExpectedPlanSHA,
			"actualPlanSha256":   preview.PlanSHA256,
		})
	}
	// Execute persistent upgrade via official Helm Server-Side Apply.
	upgPayload := upgradeRequest{
		Connection:               req.Preview.Connection,
		Release:                  req.Preview.Release,
		Chart:                    req.Preview.Chart,
		Values:                   req.Preview.Values,
		ValuesPolicy:             req.Preview.ValuesPolicy,
		ServerSideApply:          "TRUE",
		ForceConflicts:           req.Preview.ForceConflicts,
		DisableOpenAPIValidation: req.Preview.DisableOpenAPIValidation,
		WaitStrategy:             req.WaitStrategy,
		WaitForJobs:              req.WaitForJobs,
		MaxHistory:               req.MaxHistory,
		Description:              req.Description,
		Labels:                   req.Labels,
		PostRenderer:             req.Preview.PostRenderer,
		Guardrails:               req.Preview.Guardrails,
	}
	fieldMgr := req.Preview.FieldManager
	if fieldMgr == "" {
		fieldMgr = "helm"
	}
	approved := &approvedPlanBinding{
		manifestSHA: preview.ManifestSHA256,
		hooksSHA:    previewHooksSHA,
	}
	upgEnv := executeUpgrade(ctx, upgPayload, fieldMgr, approved)
	if !upgEnv.OK {
		return upgEnv
	}
	upgRes := upgEnv.Result.(upgradeResult)
	prev := releaseSummaryDTO{}
	if upgRes.PreviousRelease != nil {
		prev = *upgRes.PreviousRelease
	}
	clusterInfo := upgRes.Cluster
	if preview.Cluster != nil {
		clusterInfo.ServerWarnings = mergeServerWarnings(preview.Cluster.ServerWarnings, upgRes.Cluster.ServerWarnings)
	}
	return okEnvelope(ssaUpgradeResult{
		Cluster:         clusterInfo,
		PreviousRelease: prev,
		Release:         upgRes.Release,
		PlanSHA256:      preview.PlanSHA256,
		ManifestSHA256:  upgRes.ManifestSHA256,
		ChartSHA256:     upgRes.ChartSHA256,
		FieldManager:    fieldMgr,
		Resources:       upgRes.Resources,
	})
}
