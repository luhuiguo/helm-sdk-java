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
	"unicode/utf8"

	"helm.sh/helm/v4/pkg/action"
	"helm.sh/helm/v4/pkg/chart/common"
	v2util "helm.sh/helm/v4/pkg/chart/v2/util"
	"helm.sh/helm/v4/pkg/kube"
	"helm.sh/helm/v4/pkg/postrenderer"
	rcommon "helm.sh/helm/v4/pkg/release/common"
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

const defaultStatusComputeWorkers = 8

func defaultWaitOptions(ctx context.Context) []kube.WaitOption {
	return []kube.WaitOption{
		kube.WithWaitContext(ctx),
		kube.WithStatusComputeWorkers(defaultStatusComputeWorkers),
	}
}

func validateFieldManager(raw string) error {
	if raw == "" {
		return nil
	}
	if len(raw) > 128 || strings.TrimSpace(raw) != raw {
		return errors.New("fieldManager must be trimmed and <= 128 bytes")
	}
	for _, r := range raw {
		if r <= 0x20 || r == 0x7f {
			return errors.New("fieldManager must not contain whitespace or control characters")
		}
	}
	return nil
}

func releaseNotes(rel *v1release.Release) string {
	if rel == nil || rel.Info == nil {
		return ""
	}
	return rel.Info.Notes
}

type limitedBufferWriter struct {
	buf   bytes.Buffer
	limit int
}

func (w *limitedBufferWriter) Write(p []byte) (int, error) {
	if w.limit > 0 {
		remaining := w.limit - w.buf.Len()
		if remaining > 0 {
			if len(p) > remaining {
				_, _ = w.buf.Write(p[:remaining])
			} else {
				_, _ = w.buf.Write(p)
			}
		}
	}
	return len(p), nil
}

func truncateValidUTF8(raw []byte) string {
	if len(raw) == 0 || utf8.Valid(raw) {
		return string(raw)
	}
	// Trim up to 3 trailing bytes if truncation landed inside a multi-byte UTF-8 rune.
	for trim := 1; trim <= 3 && trim <= len(raw); trim++ {
		if utf8.Valid(raw[:len(raw)-trim]) {
			return string(raw[:len(raw)-trim])
		}
	}
	return strings.ToValidUTF8(string(raw), "")
}

func checkLiveGuardrails(session *clusterSession, cfg *action.Configuration, docs []parsedManifestResource, releaseName, namespace string, policy *guardrailPolicy, isMutation bool) (envelope, bool) {
	if !needsLiveGuardrailCheck(policy) {
		return envelope{OK: true}, true
	}
	dyn, dynErr := session.dynamicClient()
	if dynErr != nil {
		return classifyClusterError(session, dynErr, isMutation), false
	}
	mapper, mapErr := cfg.RESTClientGetter.ToRESTMapper()
	if mapErr != nil {
		return classifyClusterError(session, mapErr, isMutation), false
	}
	if err := checkLiveGuardrailsOnObjects(session.ctx, dyn, mapper, docs, releaseName, namespace, policy); err != nil {
		var pve *policyViolationError
		if errors.As(err, &pve) {
			if isMutation {
				return failMutation("POLICY_VIOLATION", pve.Error(), false, 0, "", nil), false
			}
			return fail("POLICY_VIOLATION", pve.Error()), false
		}
		return classifyClusterError(session, err, isMutation), false
	}
	return envelope{OK: true}, true
}

var (
	installLiveHookEvents         = []v1release.HookEvent{v1release.HookPreInstall, v1release.HookPostInstall}
	installRollbackLiveHookEvents = []v1release.HookEvent{v1release.HookPreInstall, v1release.HookPostInstall, v1release.HookPreDelete, v1release.HookPostDelete}
	upgradeLiveHookEvents         = []v1release.HookEvent{v1release.HookPreUpgrade, v1release.HookPostUpgrade}
	rollbackLiveHookEvents        = []v1release.HookEvent{v1release.HookPreRollback, v1release.HookPostRollback}
	uninstallLiveHookEvents       = []v1release.HookEvent{v1release.HookPreDelete, v1release.HookPostDelete}
)

func isStoreOnlyTestHooks(policy *guardrailPolicy) bool {
	return policy != nil && strings.ToUpper(strings.TrimSpace(policy.TestHookPolicy)) == "STORE_ONLY_TEST_HOOKS"
}

func hooksDisabledForInstallOrUpgrade(disableHooks bool, policy *guardrailPolicy) bool {
	return disableHooks || isStoreOnlyTestHooks(policy)
}

func checkLiveHookGuardrails(session *clusterSession, cfg *action.Configuration, hooks []*v1release.Hook, namespace string, policy *guardrailPolicy, isMutation bool) (envelope, bool) {
	if !needsLiveForbiddenMetadataCheck(policy) || len(hooks) == 0 {
		return envelope{OK: true}, true
	}
	hookDocs, perr := parseHookDocuments(hooks, namespace)
	if perr != nil {
		if isMutation {
			return failMutation("POLICY_VIOLATION", perr.Error(), false, 0, "", nil), false
		}
		return fail("POLICY_VIOLATION", perr.Error()), false
	}
	if len(hookDocs) == 0 {
		return envelope{OK: true}, true
	}
	dyn, dynErr := session.dynamicClient()
	if dynErr != nil {
		return classifyClusterError(session, dynErr, isMutation), false
	}
	mapper, mapErr := cfg.RESTClientGetter.ToRESTMapper()
	if mapErr != nil {
		return classifyClusterError(session, mapErr, isMutation), false
	}
	if err := checkLiveForbiddenMetadataOnObjects(session.ctx, dyn, mapper, hookDocs, policy); err != nil {
		var pve *policyViolationError
		if errors.As(err, &pve) {
			if isMutation {
				return failMutation("POLICY_VIOLATION", pve.Error(), false, 0, "", nil), false
			}
			return fail("POLICY_VIOLATION", pve.Error()), false
		}
		return classifyClusterError(session, err, isMutation), false
	}
	return envelope{OK: true}, true
}

func makeLiveHookChecker(session *clusterSession, cfg *action.Configuration, policy *guardrailPolicy) func([]parsedManifestResource) error {
	if !needsLiveForbiddenMetadataCheck(policy) {
		return nil
	}
	return func(hookDocs []parsedManifestResource) error {
		dyn, dynErr := session.dynamicClient()
		if dynErr != nil {
			return dynErr
		}
		mapper, mapErr := cfg.RESTClientGetter.ToRESTMapper()
		if mapErr != nil {
			return mapErr
		}
		return checkLiveForbiddenMetadataOnObjects(session.ctx, dyn, mapper, hookDocs, policy)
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
	FieldManager             string                 `json:"fieldManager,omitempty"`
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
	HideSecret               bool                   `json:"hideSecret,omitempty"`
	PostRenderer             *postRendererSpec      `json:"postRenderer,omitempty"`
	Guardrails               *guardrailPolicy       `json:"guardrails,omitempty"`
}

type installResult struct {
	Cluster        clusterVersionDTO    `json:"cluster"`
	Release        releaseSummaryDTO    `json:"release"`
	ChartSHA256    string               `json:"chartSha256,omitempty"`
	ManifestSHA256 string               `json:"manifestSha256"`
	Notes          string               `json:"notes,omitempty"`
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
	if req.HideSecret && dryRunStrat == action.DryRunNone {
		return failMutation("INVALID_REQUEST", "hideSecret is only permitted when dryRunStrategy is CLIENT or SERVER.", false, 0, "", map[string]string{"field": "hideSecret"})
	}
	if err := validateFieldManager(req.FieldManager); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "fieldManager"})
	}
	if err := validateGuardrailPolicy(req.Guardrails); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "guardrails"})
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
	session.ssaFieldManager = req.FieldManager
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

	effectiveDisableHooks := hooksDisabledForInstallOrUpgrade(req.DisableHooks, req.Guardrails)
	installHookEvents := installLiveHookEvents
	if req.RollbackOnFailure {
		installHookEvents = installRollbackLiveHookEvents
	}

	// Optional pre-flight guardrail check using an isolated action.Configuration
	// because Helm's Install with DryRunClient replaces cfg.KubeClient and cfg.Releases in place.
	if req.Guardrails != nil {
		if req.Guardrails.RequireHelmOwnership && req.TakeOwnership {
			return failMutation("POLICY_VIOLATION", "Cannot combine requireHelmOwnership with takeOwnership.", false, 0, "", nil)
		}
		preCfg, perr := session.actionConfig(req.Release.Namespace)
		if perr != nil {
			return classifyClusterError(session, perr, true)
		}
		pre := action.NewInstall(preCfg)
		pre.Namespace = req.Release.Namespace
		pre.ReleaseName = releaseName
		pre.Replace = req.Replace
		if req.ServerSideApply != nil {
			pre.ServerSideApply = *req.ServerSideApply
		}
		pre.ForceConflicts = req.ForceConflicts
		pre.ForceReplace = req.ForceReplace
		pre.TakeOwnership = req.TakeOwnership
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
		pre.HideSecret = req.HideSecret
		if pr != nil {
			pre.PostRenderer = pr
			pre.PostRenderStrategy = prStrat
		}
		pre.DisableOpenAPIValidation = true
		preRes, perr := pre.RunWithContext(session.ctx, captured.Chart, vals)
		if perr != nil {
			var statusErr *apierrors.StatusError
			lowerErr := strings.ToLower(perr.Error())
			if errors.As(perr, &statusErr) || errors.Is(perr, context.Canceled) || errors.Is(perr, context.DeadlineExceeded) ||
				strings.Contains(lowerErr, "cannot reuse a name that is still in use") ||
				strings.Contains(lowerErr, "cannot re-use a name that is still in use") {
				return classifyClusterError(session, perr, true)
			}
			return failMutation("POLICY_VIOLATION", "Guardrail preflight render failed.", false, 0, "", extractTemplateErrorLocation(perr))
		}
		if v1Pre, ok := preRes.(*v1release.Release); ok {
			hasCRDs := len(captured.Chart.CRDObjects()) > 0
			preDocs, gerr := checkGuardrailManifest(req.Guardrails, v1Pre.Manifest, req.Release.Namespace, len(v1Pre.Hooks) > 0, hasCRDs)
			if gerr != nil {
				return failMutation("POLICY_VIOLATION", gerr.Error(), false, 0, "", nil)
			}
			if herr := checkGuardrailHooks(req.Guardrails, v1Pre.Hooks, req.Release.Namespace); herr != nil {
				return failMutation("POLICY_VIOLATION", herr.Error(), false, 0, "", nil)
			}
			if liveEnv, ok := checkLiveGuardrails(session, preCfg, preDocs, releaseName, req.Release.Namespace, req.Guardrails, true); !ok {
				return liveEnv
			}
			if !effectiveDisableHooks {
				if hookLiveEnv, ok := checkLiveHookGuardrails(session, preCfg, selectHooksByEvents(v1Pre.Hooks, installHookEvents...), req.Release.Namespace, req.Guardrails, true); !ok {
					return hookLiveEnv
				}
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
	act.DisableHooks = effectiveDisableHooks
	act.SkipCRDs = req.SkipCRDs
	act.SubNotes = req.SubNotes
	act.EnableDNS = req.EnableDNS
	act.SkipSchemaValidation = req.SkipSchemaValidation
	act.DisableOpenAPIValidation = req.DisableOpenAPIValidation
	act.RollbackOnFailure = req.RollbackOnFailure
	act.WaitStrategy = waitStrat
	act.WaitOptions = defaultWaitOptions(session.ctx)
	act.WaitForJobs = req.WaitForJobs
	act.Timeout = session.timeout
	act.Description = req.Description
	act.Labels = cloneStringMap(req.Labels)
	act.DryRunStrategy = dryRunStrat
	act.HideSecret = req.HideSecret
	if pr != nil {
		act.PostRenderer = pr
		act.PostRenderStrategy = prStrat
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
		guardDrv := &guardedStorageDriver{
			inner:             cfg.Releases.Driver,
			namespace:         req.Release.Namespace,
			releaseName:       releaseName,
			hasCRDs:           len(captured.Chart.CRDObjects()) > 0,
			disableHooks:      effectiveDisableHooks,
			primaryHookEvents: installHookEvents,
			guardrails:        req.Guardrails,
			hasPrior:          false,
			checkHookLive:     makeLiveHookChecker(session, cfg, req.Guardrails),
		}
		if needsLiveGuardrailCheck(req.Guardrails) {
			guardDrv.checkOwner = func(nextDocs []parsedManifestResource) error {
				dyn, dynErr := session.dynamicClient()
				if dynErr != nil {
					return dynErr
				}
				mapper, mapErr := cfg.RESTClientGetter.ToRESTMapper()
				if mapErr != nil {
					return mapErr
				}
				return checkLiveGuardrailsOnObjects(session.ctx, dyn, mapper, nextDocs, releaseName, req.Release.Namespace, req.Guardrails)
			}
		}
		cfg.Releases.Driver = guardDrv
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
		Notes:          releaseNotes(v1Rel),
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
	FieldManager             string                 `json:"fieldManager,omitempty"`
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
	HideSecret               bool                   `json:"hideSecret,omitempty"`
	PostRenderer             *postRendererSpec      `json:"postRenderer,omitempty"`
	Guardrails               *guardrailPolicy       `json:"guardrails,omitempty"`
}

type upgradeResult struct {
	Cluster         clusterVersionDTO    `json:"cluster"`
	PreviousRelease *releaseSummaryDTO   `json:"previousRelease,omitempty"`
	Release         releaseSummaryDTO    `json:"release"`
	ChartSHA256     string               `json:"chartSha256,omitempty"`
	ManifestSHA256  string               `json:"manifestSha256"`
	Notes           string               `json:"notes,omitempty"`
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
	if req.HideSecret && dryRunStrat == action.DryRunNone {
		return failMutation("INVALID_REQUEST", "hideSecret is only permitted when dryRunStrategy is CLIENT or SERVER.", false, 0, "", map[string]string{"field": "hideSecret"})
	}
	effectiveFieldMgr := ssaFieldManager
	if effectiveFieldMgr == "" {
		effectiveFieldMgr = req.FieldManager
	}
	if err := validateFieldManager(effectiveFieldMgr); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "fieldManager"})
	}
	if err := validateGuardrailPolicy(req.Guardrails); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "guardrails"})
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
	session.ssaFieldManager = effectiveFieldMgr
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
	cur, gerr := getAct.Run(req.Release.Name)
	var isUninstalled bool
	if gerr == nil {
		if v1Cur, ok := cur.(*v1release.Release); ok {
			prior = v1Cur
			isUninstalled = prior != nil && prior.Info != nil && prior.Info.Status == rcommon.StatusUninstalled
		}
	}
	if req.InstallIfMissing && (errors.Is(gerr, driver.ErrReleaseNotFound) || isUninstalled) {
		// Enforce optimistic concurrency pins BEFORE delegating to install,
		// including when reinstalling a keepHistory UNINSTALLED release.
		if req.Guardrails != nil {
			if isUninstalled && prior != nil {
				if req.Guardrails.ExpectedLatestRevision > 0 && prior.Version != req.Guardrails.ExpectedLatestRevision {
					return failMutation("REVISION_CONFLICT", fmt.Sprintf("Expected latest revision %d, found %d.", req.Guardrails.ExpectedLatestRevision, prior.Version), false, 0, "", nil)
				}
				if req.Guardrails.ExpectedManifestSHA256 != "" && sha256Hex([]byte(prior.Manifest)) != req.Guardrails.ExpectedManifestSHA256 {
					return failMutation("POLICY_VIOLATION", "Stored release manifest digest did not match expectedManifestSha256.", false, 0, "", nil)
				}
			} else {
				if req.Guardrails.ExpectedLatestRevision > 0 {
					return failMutation("REVISION_CONFLICT", fmt.Sprintf("Expected latest revision %d, but no prior release exists.", req.Guardrails.ExpectedLatestRevision), false, 0, "", nil)
				}
				if req.Guardrails.ExpectedManifestSHA256 != "" {
					return failMutation("POLICY_VIOLATION", "Expected stored release manifest digest, but no prior release exists.", false, 0, "", nil)
				}
			}
		}
		// Delegate cleanly to official Install when explicitly requested via installIfMissing,
		// setting Replace=true when reinstalling a release retained via keepHistory (matching pkg/cmd/upgrade.go).
		installPayload := installRequest{
			Connection:               req.Connection,
			Release:                  req.Release,
			Chart:                    req.Chart,
			Values:                   req.Values,
			CreateNamespace:          req.CreateNamespace,
			Replace:                  isUninstalled,
			FieldManager:             effectiveFieldMgr,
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
			HideSecret:               req.HideSecret,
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
		rawInstall, merr := json.Marshal(installPayload)
		if merr != nil {
			return failMutation("INTERNAL_ERROR", "Could not encode delegated install request.", false, 0, "", nil)
		}
		insEnv := handleInstall(ctx, rawInstall)
		if !insEnv.OK {
			return insEnv
		}
		insRes, ok := insEnv.Result.(installResult)
		if !ok {
			return failMutation("INTERNAL_ERROR", "Unexpected delegated install result.", false, 0, "", nil)
		}
		return okEnvelope(upgradeResult{
			Cluster:        insRes.Cluster,
			Release:        insRes.Release,
			ChartSHA256:    insRes.ChartSHA256,
			ManifestSHA256: insRes.ManifestSHA256,
			Notes:          insRes.Notes,
			Resources:      insRes.Resources,
		})
	} else if gerr != nil {
		return classifyClusterError(session, gerr, true)
	}

	// Resolve the actual Helm upgrade baseline (Deployed revision when latest is
	// FAILED/non-DEPLOYED, matching Helm v4 pkg/action/upgrade.go lines 251-270)
	// separately from `prior` (latest revision, used for optimistic concurrency pins).
	baselineRel, berr := resolveUpgradeBaseline(cfg, req.Release.Name, prior)
	if berr != nil {
		return classifyClusterError(session, berr, true)
	}
	effectiveDisableHooks := hooksDisabledForInstallOrUpgrade(req.DisableHooks, req.Guardrails)

	var rbTarget *v1release.Release
	if req.RollbackOnFailure && (req.Guardrails != nil || approved != nil) {
		var rbErr error
		rbTarget, rbErr = resolveRollbackTarget(cfg, req.Release.Name)
		if rbErr != nil {
			return classifyClusterError(session, rbErr, true)
		}
	}

	// Optional Guardrail checks before any cluster mutation.
	var baselineDocs []parsedManifestResource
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
		baselineDocs, perrParse = parseManifestDocuments(baselineRel.Manifest, req.Release.Namespace)
		if perrParse != nil {
			return failMutation("POLICY_VIOLATION", "Could not parse existing release manifest.", false, 0, "", nil)
		}
		preCfg, perr := session.actionConfig(req.Release.Namespace)
		if perr != nil {
			return classifyClusterError(session, perr, true)
		}
		// If automatic rollbackOnFailure is enabled, validate the candidate
		// recovery revision's manifest, hooks, and live objects BEFORE any write.
		if req.RollbackOnFailure && rbTarget != nil {
			rbDocs, gerr := checkGuardrailManifest(req.Guardrails, rbTarget.Manifest, req.Release.Namespace, len(rbTarget.Hooks) > 0, false)
			if gerr != nil {
				return failMutation("POLICY_VIOLATION", "Automatic rollback recovery target violates guardrails: "+gerr.Error(), false, 0, "", nil)
			}
			if herr := checkGuardrailHooks(req.Guardrails, rbTarget.Hooks, req.Release.Namespace); herr != nil {
				return failMutation("POLICY_VIOLATION", "Automatic rollback recovery target hooks violate guardrails: "+herr.Error(), false, 0, "", nil)
			}
			if liveEnv, ok := checkLiveGuardrails(session, preCfg, rbDocs, req.Release.Name, req.Release.Namespace, req.Guardrails, true); !ok {
				return liveEnv
			}
			if !effectiveDisableHooks {
				if hookLiveEnv, ok := checkLiveHookGuardrails(session, preCfg, selectHooksByEvents(rbTarget.Hooks, rollbackLiveHookEvents...), req.Release.Namespace, req.Guardrails, true); !ok {
					return hookLiveEnv
				}
			}
		}
		pre := action.NewUpgrade(preCfg)
		pre.Namespace = req.Release.Namespace
		pre.ServerSideApply = ssaMode
		pre.ForceConflicts = req.ForceConflicts
		pre.ForceReplace = req.ForceReplace
		pre.TakeOwnership = req.TakeOwnership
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
		pre.HideSecret = req.HideSecret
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
			if herr := checkGuardrailHooks(req.Guardrails, v1Pre.Hooks, req.Release.Namespace); herr != nil {
				return failMutation("POLICY_VIOLATION", herr.Error(), false, 0, "", nil)
			}
			if req.Guardrails.RequireSameResourceSet {
				if err := checkSameResourceSet(baselineDocs, nextDocs); err != nil {
					return failMutation("POLICY_VIOLATION", err.Error(), false, 0, "", nil)
				}
			}
			if liveEnv, ok := checkLiveGuardrails(session, preCfg, mergeResourceDocs(baselineDocs, nextDocs), req.Release.Name, req.Release.Namespace, req.Guardrails, true); !ok {
				return liveEnv
			}
			if !effectiveDisableHooks {
				if hookLiveEnv, ok := checkLiveHookGuardrails(session, preCfg, selectHooksByEvents(v1Pre.Hooks, upgradeLiveHookEvents...), req.Release.Namespace, req.Guardrails, true); !ok {
					return hookLiveEnv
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
	act.DisableHooks = effectiveDisableHooks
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
	act.WaitOptions = defaultWaitOptions(session.ctx)
	act.WaitForJobs = req.WaitForJobs
	act.Timeout = session.timeout
	act.Description = req.Description
	act.Labels = cloneStringMap(req.Labels)
	act.DryRunStrategy = dryRunStrat
	act.HideSecret = req.HideSecret
	if pr != nil {
		act.PostRenderer = pr
		act.PostRenderStrategy = prStrat
	}
	if req.Guardrails != nil || approved != nil {
		// Leave act.MaxHistory=0 so Helm's Storage.Create does not DELETE old
		// revisions before guardedStorageDriver.Create finishes validation.
		guardDrv := &guardedStorageDriver{
			inner:              cfg.Releases.Driver,
			namespace:          req.Release.Namespace,
			releaseName:        req.Release.Name,
			hasCRDs:            len(captured.Chart.CRDObjects()) > 0,
			disableHooks:       effectiveDisableHooks,
			primaryHookEvents:  upgradeLiveHookEvents,
			rollbackHookEvents: rollbackLiveHookEvents,
			guardrails:         req.Guardrails,
			hasPrior:           true,
			priorDocs:          baselineDocs,
			approved:           approved,
			maxHistory:         req.MaxHistory,
			checkHookLive:      makeLiveHookChecker(session, cfg, req.Guardrails),
		}
		if req.RollbackOnFailure && rbTarget != nil {
			guardDrv.allowRollback = true
			guardDrv.rollbackManifestSHA = sha256Hex([]byte(rbTarget.Manifest))
			guardDrv.rollbackHooksSHA = computeHooksDigest(rbTarget.Hooks)
		}
		if needsLiveGuardrailCheck(req.Guardrails) {
			guardDrv.checkOwner = func(liveDocs []parsedManifestResource) error {
				dyn, dynErr := session.dynamicClient()
				if dynErr != nil {
					return dynErr
				}
				mapper, mapErr := cfg.RESTClientGetter.ToRESTMapper()
				if mapErr != nil {
					return mapErr
				}
				return checkLiveGuardrailsOnObjects(session.ctx, dyn, mapper, liveDocs, req.Release.Name, req.Release.Namespace, req.Guardrails)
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
		Notes:           releaseNotes(v1Rel),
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
	FieldManager    string                 `json:"fieldManager,omitempty"`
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
	if err := validateFieldManager(req.FieldManager); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "fieldManager"})
	}
	if err := validateGuardrailPolicy(req.Guardrails); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "guardrails"})
	}
	readOnly := dryRunStrat != action.DryRunNone
	session, err := openClusterSession(ctx, req.Connection, readOnly)
	if err != nil {
		return classifyClusterError(nil, err, true)
	}
	session.ssaFieldManager = req.FieldManager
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
	prior, ok := curObj.(*v1release.Release)
	if !ok || prior == nil {
		return failMutation("INTERNAL_ERROR", "Unexpected Helm release result.", false, 0, "", nil)
	}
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
	targetRel, ok := targetObj.(*v1release.Release)
	if !ok || targetRel == nil {
		return failMutation("INTERNAL_ERROR", "Unexpected Helm target release result.", false, 0, "", nil)
	}

	var priorDocs []parsedManifestResource
	if req.Guardrails != nil {
		if req.Guardrails.ExpectedLatestRevision > 0 && prior.Version != req.Guardrails.ExpectedLatestRevision {
			return failMutation("REVISION_CONFLICT", fmt.Sprintf("Expected latest revision %d, found %d.", req.Guardrails.ExpectedLatestRevision, prior.Version), false, 0, "", nil)
		}
		if req.Guardrails.ExpectedTargetManifestSHA256 != "" && sha256Hex([]byte(targetRel.Manifest)) != req.Guardrails.ExpectedTargetManifestSHA256 {
			return failMutation("POLICY_VIOLATION", "Target historical manifest digest did not match expectedTargetManifestSha256.", false, 0, "", nil)
		}
		priorDocs, _ = parseManifestDocuments(prior.Manifest, req.Release.Namespace)
		targetDocs, gerr := checkGuardrailManifest(req.Guardrails, targetRel.Manifest, req.Release.Namespace, len(targetRel.Hooks) > 0, false)
		if gerr != nil {
			return failMutation("POLICY_VIOLATION", gerr.Error(), false, 0, "", nil)
		}
		if herr := checkGuardrailHooks(req.Guardrails, targetRel.Hooks, req.Release.Namespace); herr != nil {
			return failMutation("POLICY_VIOLATION", herr.Error(), false, 0, "", nil)
		}
		if req.Guardrails.RequireSameResourceSet {
			if err := checkSameResourceSet(priorDocs, targetDocs); err != nil {
				return failMutation("POLICY_VIOLATION", err.Error(), false, 0, "", nil)
			}
		}
		if liveEnv, ok := checkLiveGuardrails(session, cfg, mergeResourceDocs(priorDocs, targetDocs), req.Release.Name, req.Release.Namespace, req.Guardrails, true); !ok {
			return liveEnv
		}
		if !req.DisableHooks {
			if hookLiveEnv, ok := checkLiveHookGuardrails(session, cfg, selectHooksByEvents(targetRel.Hooks, rollbackLiveHookEvents...), req.Release.Namespace, req.Guardrails, true); !ok {
				return hookLiveEnv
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
	if req.MaxHistory > 0 && req.Guardrails == nil {
		act.MaxHistory = req.MaxHistory
	}
	act.WaitStrategy = waitStrat
	act.WaitOptions = defaultWaitOptions(session.ctx)
	act.WaitForJobs = req.WaitForJobs
	act.Timeout = session.timeout
	act.Description = req.Description
	act.DryRunStrategy = dryRunStrat
	if req.Guardrails != nil {
		guardDrv := &guardedStorageDriver{
			inner:             cfg.Releases.Driver,
			namespace:         req.Release.Namespace,
			releaseName:       req.Release.Name,
			hasCRDs:           false,
			disableHooks:      req.DisableHooks,
			primaryHookEvents: rollbackLiveHookEvents,
			guardrails:        req.Guardrails,
			hasPrior:          true,
			priorDocs:         priorDocs,
			maxHistory:        req.MaxHistory,
			checkHookLive:     makeLiveHookChecker(session, cfg, req.Guardrails),
		}
		if needsLiveGuardrailCheck(req.Guardrails) {
			guardDrv.checkOwner = func(nextDocs []parsedManifestResource) error {
				dyn, dynErr := session.dynamicClient()
				if dynErr != nil {
					return dynErr
				}
				mapper, mapErr := cfg.RESTClientGetter.ToRESTMapper()
				if mapErr != nil {
					return mapErr
				}
				return checkLiveGuardrailsOnObjects(session.ctx, dyn, mapper, nextDocs, req.Release.Name, req.Release.Namespace, req.Guardrails)
			}
		}
		cfg.Releases.Driver = guardDrv
	}

	if err := act.Run(req.Release.Name); err != nil {
		var gae *guardrailAbortError
		if errors.As(err, &gae) {
			return failMutation(gae.code, gae.message, session.mutationAttempted.Load(), 0, "", gae.details)
		}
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
	if err := validateGuardrailPolicy(req.Guardrails); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "guardrails"})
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
			if req.IgnoreNotFound && errors.Is(err, driver.ErrReleaseNotFound) &&
				req.Guardrails.ExpectedLatestRevision == 0 && req.Guardrails.ExpectedManifestSHA256 == "" {
				// Release is absent and caller requested idempotent uninstall without existence pins.
			} else {
				return classifyClusterError(session, err, true)
			}
		} else {
			prior, ok := curObj.(*v1release.Release)
			if !ok || prior == nil {
				return failMutation("INTERNAL_ERROR", "Unexpected Helm release result.", false, 0, "", nil)
			}
			if req.Guardrails.ExpectedLatestRevision > 0 && prior.Version != req.Guardrails.ExpectedLatestRevision {
				return failMutation("REVISION_CONFLICT", fmt.Sprintf("Expected latest revision %d, found %d.", req.Guardrails.ExpectedLatestRevision, prior.Version), false, 0, "", nil)
			}
			if req.Guardrails.ExpectedManifestSHA256 != "" && sha256Hex([]byte(prior.Manifest)) != req.Guardrails.ExpectedManifestSHA256 {
				return failMutation("POLICY_VIOLATION", "Stored manifest digest did not match expectedManifestSha256.", false, 0, "", nil)
			}
			priorDocs, gerr := checkGuardrailManifest(req.Guardrails, prior.Manifest, req.Release.Namespace, len(prior.Hooks) > 0, false)
			if gerr != nil {
				return failMutation("POLICY_VIOLATION", gerr.Error(), false, 0, "", nil)
			}
			if herr := checkGuardrailHooks(req.Guardrails, prior.Hooks, req.Release.Namespace); herr != nil {
				return failMutation("POLICY_VIOLATION", herr.Error(), false, 0, "", nil)
			}
			if liveEnv, ok := checkLiveGuardrails(session, cfg, priorDocs, req.Release.Name, req.Release.Namespace, req.Guardrails, true); !ok {
				return liveEnv
			}
			if !req.DisableHooks {
				if hookLiveEnv, ok := checkLiveHookGuardrails(session, cfg, selectHooksByEvents(prior.Hooks, uninstallLiveHookEvents...), req.Release.Namespace, req.Guardrails, true); !ok {
					return hookLiveEnv
				}
			}
		}
	}

	act := action.NewUninstall(cfg)
	act.KeepHistory = req.KeepHistory
	act.IgnoreNotFound = req.IgnoreNotFound
	act.DisableHooks = req.DisableHooks
	act.DeletionPropagation = prop
	act.WaitStrategy = waitStrat
	act.WaitOptions = defaultWaitOptions(session.ctx)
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
	if err := validateGuardrailPolicy(req.Guardrails); err != nil {
		return failMutation("INVALID_REQUEST", err.Error(), false, 0, "", map[string]string{"field": "guardrails"})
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
			if prior, ok := curObj.(*v1release.Release); ok {
				if req.Guardrails.ExpectedLatestRevision > 0 && prior.Version != req.Guardrails.ExpectedLatestRevision {
					return failMutation("REVISION_CONFLICT", "Release revision did not match expectedLatestRevision.", false, 0, "", nil)
				}
				candidateHooks := selectCandidateTestHooks(prior.Hooks, req.Filters)
				if herr := checkGuardrailHooks(req.Guardrails, candidateHooks, req.Release.Namespace); herr != nil {
					return failMutation("POLICY_VIOLATION", herr.Error(), false, 0, "", nil)
				}
				if hookLiveEnv, ok := checkLiveHookGuardrails(session, cfg, candidateHooks, req.Release.Namespace, req.Guardrails, true); !ok {
					return hookLiveEnv
				}
			}
		} else {
			return classifyClusterError(session, err, true)
		}
	}

	act := action.NewReleaseTesting(cfg)
	act.Namespace = req.Release.Namespace
	act.Timeout = session.timeout
	act.WaitOptions = defaultWaitOptions(session.ctx)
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
		lw := &limitedBufferWriter{limit: 1 << 20}
		_ = act.GetPodLogs(lw, v1Rel)
		logs = truncateValidUTF8(lw.buf.Bytes())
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
	Mode                     string                  `json:"mode"` // OFFLINE_RENDER | HELM_CLUSTER_PREVIEW | SERVER_DRY_RUN
	Connection               *clusterConnectionInput `json:"connection,omitempty"`
	Release                  releaseRefInput         `json:"release"`
	Chart                    chartInput              `json:"chart"`
	Values                   *valuesInput            `json:"values,omitempty"`
	DisableHooks             bool                    `json:"disableHooks,omitempty"`
	SkipCRDs                 bool                    `json:"skipCrds,omitempty"`
	SkipSchemaValidation     bool                    `json:"skipSchemaValidation,omitempty"`
	SubNotes                 bool                    `json:"subNotes,omitempty"`
	EnableDNS                bool                    `json:"enableDns,omitempty"`
	DisableOpenAPIValidation bool                    `json:"disableOpenApiValidation,omitempty"`
	HideSecret               bool                    `json:"hideSecret,omitempty"`
	PostRenderer             *postRendererSpec       `json:"postRenderer,omitempty"`
	Guardrails               *guardrailPolicy        `json:"guardrails,omitempty"`
}

func handlePreviewInstall(ctx context.Context, raw json.RawMessage) envelope {
	var req previewInstallRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid previewInstall request.")
	}
	if err := validateReleaseRef(req.Release); err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	if err := validateGuardrailPolicy(req.Guardrails); err != nil {
		return failDetails("INVALID_REQUEST", err.Error(), map[string]string{"field": "guardrails"})
	}
	mode := strings.ToUpper(strings.TrimSpace(req.Mode))
	if mode == "" {
		mode = "OFFLINE_RENDER"
	}
	switch mode {
	case "OFFLINE_RENDER", "HELM_CLUSTER_PREVIEW", "SERVER_DRY_RUN":
	default:
		return failDetails("INVALID_REQUEST", "Unsupported preview mode.", map[string]string{"field": "mode"})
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
		cfg := new(action.Configuration)
		cfg.Capabilities = caps
		act := action.NewInstall(cfg)
		act.Namespace = req.Release.Namespace
		act.ReleaseName = req.Release.Name
		act.DryRunStrategy = action.DryRunClient
		act.DisableHooks = req.DisableHooks
		act.SkipCRDs = req.SkipCRDs
		act.SkipSchemaValidation = req.SkipSchemaValidation
		act.SubNotes = req.SubNotes
		act.EnableDNS = req.EnableDNS
		act.HideSecret = req.HideSecret
		act.DisableOpenAPIValidation = true
		if pr != nil {
			act.PostRenderer = pr
			act.PostRenderStrategy = prStrat
		}
		relObj, err := act.RunWithContext(ctx, captured.Chart, vals)
		if err != nil {
			return failDetails("RENDER_ERROR", "Offline install preview failed.", extractTemplateErrorLocation(err))
		}
		v1Rel, ok := relObj.(*v1release.Release)
		if !ok || v1Rel == nil {
			return fail("INTERNAL_ERROR", "Unexpected Helm release result.")
		}
		docs, gerr := checkGuardrailManifest(req.Guardrails, v1Rel.Manifest, req.Release.Namespace, len(v1Rel.Hooks) > 0, len(captured.Chart.CRDObjects()) > 0)
		if gerr != nil {
			return fail("POLICY_VIOLATION", gerr.Error())
		}
		if herr := checkGuardrailHooks(req.Guardrails, v1Rel.Hooks, req.Release.Namespace); herr != nil {
			return fail("POLICY_VIOLATION", herr.Error())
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
	act.DisableHooks = req.DisableHooks
	act.SkipCRDs = req.SkipCRDs
	act.SkipSchemaValidation = req.SkipSchemaValidation
	act.SubNotes = req.SubNotes
	act.EnableDNS = req.EnableDNS
	act.HideSecret = req.HideSecret
	act.DisableOpenAPIValidation = req.DisableOpenAPIValidation
	if pr != nil {
		act.PostRenderer = pr
		act.PostRenderStrategy = prStrat
	}
	relObj, err := act.RunWithContext(session.ctx, captured.Chart, vals)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	v1Rel, ok := relObj.(*v1release.Release)
	if !ok || v1Rel == nil {
		return fail("INTERNAL_ERROR", "Unexpected Helm release result.")
	}
	docs, gerr := checkGuardrailManifest(req.Guardrails, v1Rel.Manifest, req.Release.Namespace, len(v1Rel.Hooks) > 0, len(captured.Chart.CRDObjects()) > 0)
	if gerr != nil {
		return fail("POLICY_VIOLATION", gerr.Error())
	}
	if herr := checkGuardrailHooks(req.Guardrails, v1Rel.Hooks, req.Release.Namespace); herr != nil {
		return fail("POLICY_VIOLATION", herr.Error())
	}
	if liveEnv, ok := checkLiveGuardrails(session, cfg, docs, req.Release.Name, req.Release.Namespace, req.Guardrails, false); !ok {
		return liveEnv
	}
	if !hooksDisabledForInstallOrUpgrade(req.DisableHooks, req.Guardrails) {
		if hookLiveEnv, ok := checkLiveHookGuardrails(session, cfg, selectHooksByEvents(v1Rel.Hooks, installLiveHookEvents...), req.Release.Namespace, req.Guardrails, false); !ok {
			return hookLiveEnv
		}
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
	Connection               clusterConnectionInput `json:"connection"`
	Release                  releaseRefInput        `json:"release"`
	Chart                    chartInput             `json:"chart"`
	Values                   *valuesInput           `json:"values,omitempty"`
	ValuesPolicy             string                 `json:"valuesPolicy,omitempty"`
	DisableHooks             bool                   `json:"disableHooks,omitempty"`
	SkipCRDs                 bool                   `json:"skipCrds,omitempty"`
	SkipSchemaValidation     bool                   `json:"skipSchemaValidation,omitempty"`
	SubNotes                 bool                   `json:"subNotes,omitempty"`
	EnableDNS                bool                   `json:"enableDns,omitempty"`
	DisableOpenAPIValidation bool                   `json:"disableOpenApiValidation,omitempty"`
	HideSecret               bool                   `json:"hideSecret,omitempty"`
	PostRenderer             *postRendererSpec      `json:"postRenderer,omitempty"`
	Guardrails               *guardrailPolicy       `json:"guardrails,omitempty"`
}

func handlePreviewUpgrade(ctx context.Context, raw json.RawMessage) envelope {
	var req previewUpgradeRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid previewUpgrade request.")
	}
	if err := validateReleaseRef(req.Release); err != nil {
		return fail("INVALID_REQUEST", err.Error())
	}
	if err := validateGuardrailPolicy(req.Guardrails); err != nil {
		return failDetails("INVALID_REQUEST", err.Error(), map[string]string{"field": "guardrails"})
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
	prior, ok := curObj.(*v1release.Release)
	if !ok || prior == nil {
		return fail("INTERNAL_ERROR", "Unexpected Helm release result.")
	}
	baselineRel, berr := resolveUpgradeBaseline(cfg, req.Release.Name, prior)
	if berr != nil {
		return classifyClusterError(session, berr, false)
	}
	act := action.NewUpgrade(cfg)
	act.Namespace = req.Release.Namespace
	act.DryRunStrategy = action.DryRunServer
	act.DisableHooks = req.DisableHooks
	act.SkipCRDs = req.SkipCRDs
	act.SkipSchemaValidation = req.SkipSchemaValidation
	act.SubNotes = req.SubNotes
	act.EnableDNS = req.EnableDNS
	act.HideSecret = req.HideSecret
	act.DisableOpenAPIValidation = req.DisableOpenAPIValidation
	if pr != nil {
		act.PostRenderer = pr
		act.PostRenderStrategy = prStrat
	}
	applyValuesPolicy(act, req.ValuesPolicy)
	nextObj, err := act.RunWithContext(session.ctx, req.Release.Name, captured.Chart, vals)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	nextRel, ok := nextObj.(*v1release.Release)
	if !ok || nextRel == nil {
		return fail("INTERNAL_ERROR", "Unexpected Helm upgrade preview result.")
	}
	baselineDocs, perr := parseManifestDocuments(baselineRel.Manifest, req.Release.Namespace)
	if perr != nil && req.Guardrails != nil {
		return fail("POLICY_VIOLATION", "Could not parse existing release manifest.")
	}
	nextDocs, gerr := checkGuardrailManifest(req.Guardrails, nextRel.Manifest, req.Release.Namespace, len(nextRel.Hooks) > 0, len(captured.Chart.CRDObjects()) > 0)
	if gerr != nil {
		return fail("POLICY_VIOLATION", gerr.Error())
	}
	if herr := checkGuardrailHooks(req.Guardrails, nextRel.Hooks, req.Release.Namespace); herr != nil {
		return fail("POLICY_VIOLATION", herr.Error())
	}
	if liveEnv, ok := checkLiveGuardrails(session, cfg, mergeResourceDocs(baselineDocs, nextDocs), req.Release.Name, req.Release.Namespace, req.Guardrails, false); !ok {
		return liveEnv
	}
	if !hooksDisabledForInstallOrUpgrade(req.DisableHooks, req.Guardrails) {
		if hookLiveEnv, ok := checkLiveHookGuardrails(session, cfg, selectHooksByEvents(nextRel.Hooks, upgradeLiveHookEvents...), req.Release.Namespace, req.Guardrails, false); !ok {
			return hookLiveEnv
		}
	}
	diffPriorDocs := baselineDocs
	if req.HideSecret {
		diffPriorDocs = filterHiddenSecrets(baselineDocs)
	}
	resources := planDiffPreview(diffPriorDocs, nextDocs)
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
	if err := validateGuardrailPolicy(req.Guardrails); err != nil {
		return failDetails("INVALID_REQUEST", err.Error(), map[string]string{"field": "guardrails"})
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
	prior, ok := curObj.(*v1release.Release)
	if !ok || prior == nil {
		return fail("INTERNAL_ERROR", "Unexpected Helm release result.")
	}
	targetRev := req.TargetRevision
	if targetRev == 0 {
		targetRev = prior.Version - 1
	}
	if targetRev < 1 {
		return fail("INVALID_REQUEST", "No prior revision available to roll back to.")
	}
	gt := action.NewGet(cfg)
	gt.Version = targetRev
	targetObj, err := gt.Run(req.Release.Name)
	if err != nil {
		return classifyClusterError(session, err, false)
	}
	target, ok := targetObj.(*v1release.Release)
	if !ok || target == nil {
		return fail("INTERNAL_ERROR", "Unexpected Helm target release result.")
	}
	priorDocs, _ := parseManifestDocuments(prior.Manifest, req.Release.Namespace)
	targetDocs, gerr := checkGuardrailManifest(req.Guardrails, target.Manifest, req.Release.Namespace, len(target.Hooks) > 0, false)
	if gerr != nil {
		return fail("POLICY_VIOLATION", gerr.Error())
	}
	if herr := checkGuardrailHooks(req.Guardrails, target.Hooks, req.Release.Namespace); herr != nil {
		return fail("POLICY_VIOLATION", herr.Error())
	}
	if liveEnv, ok := checkLiveGuardrails(session, cfg, mergeResourceDocs(priorDocs, targetDocs), req.Release.Name, req.Release.Namespace, req.Guardrails, false); !ok {
		return liveEnv
	}
	if hookLiveEnv, ok := checkLiveHookGuardrails(session, cfg, selectHooksByEvents(target.Hooks, rollbackLiveHookEvents...), req.Release.Namespace, req.Guardrails, false); !ok {
		return hookLiveEnv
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
	if err := validateGuardrailPolicy(req.Guardrails); err != nil {
		return failDetails("INVALID_REQUEST", err.Error(), map[string]string{"field": "guardrails"})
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
	prior, ok := curObj.(*v1release.Release)
	if !ok || prior == nil {
		return fail("INTERNAL_ERROR", "Unexpected Helm release result.")
	}
	docs, gerr := checkGuardrailManifest(req.Guardrails, prior.Manifest, req.Release.Namespace, len(prior.Hooks) > 0, false)
	if gerr != nil {
		return fail("POLICY_VIOLATION", gerr.Error())
	}
	if herr := checkGuardrailHooks(req.Guardrails, prior.Hooks, req.Release.Namespace); herr != nil {
		return fail("POLICY_VIOLATION", herr.Error())
	}
	if liveEnv, ok := checkLiveGuardrails(session, cfg, docs, req.Release.Name, req.Release.Namespace, req.Guardrails, false); !ok {
		return liveEnv
	}
	if hookLiveEnv, ok := checkLiveHookGuardrails(session, cfg, selectHooksByEvents(prior.Hooks, uninstallLiveHookEvents...), req.Release.Namespace, req.Guardrails, false); !ok {
		return hookLiveEnv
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
	DisableHooks             bool                   `json:"disableHooks,omitempty"`
	SkipCRDs                 bool                   `json:"skipCrds,omitempty"`
	SkipSchemaValidation     bool                   `json:"skipSchemaValidation,omitempty"`
	SubNotes                 bool                   `json:"subNotes,omitempty"`
	EnableDNS                bool                   `json:"enableDns,omitempty"`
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
	if err := validateFieldManager(req.FieldManager); err != nil {
		return failDetails("INVALID_REQUEST", err.Error(), map[string]string{"field": "fieldManager"}), ""
	}
	if err := validateGuardrailPolicy(req.Guardrails); err != nil {
		return failDetails("INVALID_REQUEST", err.Error(), map[string]string{"field": "guardrails"}), ""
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
	prior, ok := curObj.(*v1release.Release)
	if !ok || prior == nil {
		return fail("INTERNAL_ERROR", "Unexpected Helm release result."), ""
	}
	baselineRel, berr := resolveUpgradeBaseline(cfg, req.Release.Name, prior)
	if berr != nil {
		return classifyClusterError(session, berr, false), ""
	}
	effectiveDisableHooks := hooksDisabledForInstallOrUpgrade(req.DisableHooks, req.Guardrails)
	act := action.NewUpgrade(cfg)
	act.Namespace = req.Release.Namespace
	act.DryRunStrategy = action.DryRunServer
	act.ServerSideApply = "true"
	act.DisableHooks = effectiveDisableHooks
	act.SkipCRDs = req.SkipCRDs
	act.SkipSchemaValidation = req.SkipSchemaValidation
	act.SubNotes = req.SubNotes
	act.EnableDNS = req.EnableDNS
	act.DisableOpenAPIValidation = req.DisableOpenAPIValidation
	if pr != nil {
		act.PostRenderer = pr
		act.PostRenderStrategy = prStrat
	}
	applyValuesPolicy(act, req.ValuesPolicy)
	nextObj, err := act.RunWithContext(session.ctx, req.Release.Name, captured.Chart, vals)
	if err != nil {
		return classifyClusterError(session, err, false), ""
	}
	nextRel, ok := nextObj.(*v1release.Release)
	if !ok || nextRel == nil {
		return fail("INTERNAL_ERROR", "Unexpected Helm upgrade preview result."), ""
	}
	baselineDocs, perr := parseManifestDocuments(baselineRel.Manifest, req.Release.Namespace)
	if perr != nil && req.Guardrails != nil {
		return fail("POLICY_VIOLATION", "Could not parse existing release manifest."), ""
	}
	docs, gerr := checkGuardrailManifest(req.Guardrails, nextRel.Manifest, req.Release.Namespace, len(nextRel.Hooks) > 0, len(captured.Chart.CRDObjects()) > 0)
	if gerr != nil {
		return fail("POLICY_VIOLATION", gerr.Error()), ""
	}
	if herr := checkGuardrailHooks(req.Guardrails, nextRel.Hooks, req.Release.Namespace); herr != nil {
		return fail("POLICY_VIOLATION", herr.Error()), ""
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
	if needsLiveGuardrailCheck(req.Guardrails) {
		if oerr := checkLiveGuardrailsOnObjects(session.ctx, dyn, mapper, mergeResourceDocs(baselineDocs, docs), req.Release.Name, req.Release.Namespace, req.Guardrails); oerr != nil {
			var pve *policyViolationError
			if errors.As(oerr, &pve) {
				return fail("POLICY_VIOLATION", pve.Error()), ""
			}
			return classifyClusterError(session, oerr, false), ""
		}
	}
	if !effectiveDisableHooks && needsLiveForbiddenMetadataCheck(req.Guardrails) && len(nextRel.Hooks) > 0 {
		if hookLiveEnv, ok := checkLiveHookGuardrails(session, cfg, selectHooksByEvents(nextRel.Hooks, upgradeLiveHookEvents...), req.Release.Namespace, req.Guardrails, false); !ok {
			return hookLiveEnv, ""
		}
	}
	resources, pins, err := runSSADryRunPatches(session.ctx, dyn, mapper, docs, fieldMgr, req.ForceConflicts)
	if err != nil {
		return classifyClusterError(session, err, false), ""
	}
	prevSHA := sha256Hex([]byte(prior.Manifest))
	planPrevSHA := prevSHA
	if baselineRel != nil && baselineRel.Version != prior.Version {
		planPrevSHA = fmt.Sprintf("%s:baseline:%d:%s", prevSHA, baselineRel.Version, sha256Hex([]byte(baselineRel.Manifest)))
	}
	nextSHA := sha256Hex([]byte(nextRel.Manifest))
	valuesSHA := computeValuesDigest(vals)
	hooksSHA := computeHooksDigest(nextRel.Hooks)
	planSHA := computeStablePlanFingerprint(
		req.Release.Namespace,
		req.Release.Name,
		prior.Version,
		planPrevSHA,
		nextSHA,
		captured.ArchiveSHA,
		valuesSHA,
		hooksSHA,
		fieldMgr,
		req.ForceConflicts,
		effectiveDisableHooks,
		req.SkipCRDs,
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
	Preview           ssaPreviewRequest `json:"preview"`
	ExpectedPlanSHA   string            `json:"expectedPlanSha256"`
	WaitStrategy      string            `json:"waitStrategy,omitempty"`
	WaitForJobs       bool              `json:"waitForJobs,omitempty"`
	RollbackOnFailure bool              `json:"rollbackOnFailure,omitempty"`
	CleanupOnFail     bool              `json:"cleanupOnFail,omitempty"`
	MaxHistory        int               `json:"maxHistory,omitempty"`
	Description       string            `json:"description,omitempty"`
	Labels            map[string]string `json:"labels,omitempty"`
}

type ssaUpgradeResult struct {
	Cluster         clusterVersionDTO    `json:"cluster"`
	PreviousRelease releaseSummaryDTO    `json:"previousRelease"`
	Release         releaseSummaryDTO    `json:"release"`
	PlanSHA256      string               `json:"planSha256"`
	ManifestSHA256  string               `json:"manifestSha256"`
	ChartSHA256     string               `json:"chartSha256,omitempty"`
	FieldManager    string               `json:"fieldManager"`
	Notes           string               `json:"notes,omitempty"`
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
	previewRaw, merr := json.Marshal(req.Preview)
	if merr != nil {
		return failMutation("INTERNAL_ERROR", "Could not encode SSA preview request.", false, 0, "", nil)
	}
	previewEnv, previewHooksSHA := previewServerSideUpgradeInternal(ctx, previewRaw)
	if !previewEnv.OK {
		return failMutation(previewEnv.Error.Code, previewEnv.Error.Message, false, previewEnv.Error.HTTPStatus, previewEnv.Error.K8sReason, previewEnv.Error.Details)
	}
	preview, ok := previewEnv.Result.(previewResultDTO)
	if !ok {
		return failMutation("INTERNAL_ERROR", "Unexpected SSA preview result.", false, 0, "", nil)
	}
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
		DisableHooks:             req.Preview.DisableHooks,
		SkipCRDs:                 req.Preview.SkipCRDs,
		SkipSchemaValidation:     req.Preview.SkipSchemaValidation,
		SubNotes:                 req.Preview.SubNotes,
		EnableDNS:                req.Preview.EnableDNS,
		DisableOpenAPIValidation: req.Preview.DisableOpenAPIValidation,
		RollbackOnFailure:        req.RollbackOnFailure,
		CleanupOnFail:            req.CleanupOnFail,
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
	upgRes, ok := upgEnv.Result.(upgradeResult)
	if !ok {
		return failMutation("INTERNAL_ERROR", "Unexpected SSA upgrade result.", true, 0, "", nil)
	}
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
		Notes:           upgRes.Notes,
		Resources:       upgRes.Resources,
	})
}

// resolveUpgradeBaseline mirrors Helm v4 action.Upgrade.prepareUpgrade (lines 251-270):
// when the latest revision is not DEPLOYED, Helm diffs and deletes against the latest
// DEPLOYED revision if one exists, falling back to latest only on ErrNoDeployedReleases.
func resolveUpgradeBaseline(cfg *action.Configuration, name string, latest *v1release.Release) (*v1release.Release, error) {
	if latest == nil || latest.Info == nil || latest.Info.Status == rcommon.StatusDeployed {
		return latest, nil
	}
	depObj, err := cfg.Releases.Deployed(name)
	if err == nil {
		if v1Dep, ok := depObj.(*v1release.Release); ok && v1Dep != nil {
			return v1Dep, nil
		}
	}
	if err != nil && !errors.Is(err, driver.ErrNoDeployedReleases) {
		return nil, err
	}
	return latest, nil
}

// resolveRollbackTarget mirrors Helm v4 action.Upgrade.failRelease selection of the
// latest successful (Deployed or Superseded) revision for automatic rollbackOnFailure.
func resolveRollbackTarget(cfg *action.Configuration, name string) (*v1release.Release, error) {
	hist, err := action.NewHistory(cfg).Run(name)
	if err != nil {
		return nil, err
	}
	var best *v1release.Release
	for _, r := range hist {
		v1Rel, ok := r.(*v1release.Release)
		if !ok || v1Rel == nil || v1Rel.Info == nil {
			continue
		}
		if v1Rel.Info.Status != rcommon.StatusDeployed && v1Rel.Info.Status != rcommon.StatusSuperseded {
			continue
		}
		if best == nil || v1Rel.Version > best.Version {
			best = v1Rel
		}
	}
	return best, nil
}

func selectCandidateTestHooks(hooks []*v1release.Hook, filters map[string][]string) []*v1release.Hook {
	includeNames := filters["name"]
	excludeNames := filters["!name"]
	out := make([]*v1release.Hook, 0, len(hooks))
	for _, h := range hooks {
		if h == nil || !slices.Contains(h.Events, v1release.HookTest) {
			continue
		}
		if len(includeNames) > 0 && !slices.Contains(includeNames, h.Name) {
			continue
		}
		if len(excludeNames) > 0 && slices.Contains(excludeNames, h.Name) {
			continue
		}
		out = append(out, h)
	}
	return out
}

func filterHiddenSecrets(docs []parsedManifestResource) []parsedManifestResource {
	out := make([]parsedManifestResource, 0, len(docs))
	for _, d := range docs {
		if d.Kind == "Secret" && (d.APIVersion == "v1" || d.APIVersion == "") {
			continue
		}
		out = append(out, d)
	}
	return out
}
