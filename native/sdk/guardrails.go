// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"maps"
	"reflect"
	"slices"
	"strings"
	"sync"

	yaml "go.yaml.in/yaml/v3"
	"helm.sh/helm/v4/pkg/postrenderer"
	"helm.sh/helm/v4/pkg/release"
	v1release "helm.sh/helm/v4/pkg/release/v1"
	releaseutil "helm.sh/helm/v4/pkg/release/v1/util"
	"helm.sh/helm/v4/pkg/storage"
	"helm.sh/helm/v4/pkg/storage/driver"
	corev1 "k8s.io/api/core/v1"
	apierrors "k8s.io/apimachinery/pkg/api/errors"
	apimeta "k8s.io/apimachinery/pkg/api/meta"
	metav1 "k8s.io/apimachinery/pkg/apis/meta/v1"
	"k8s.io/apimachinery/pkg/apis/meta/v1/unstructured"
	"k8s.io/apimachinery/pkg/runtime/schema"
	"k8s.io/client-go/dynamic"
	syaml "sigs.k8s.io/yaml"
)

// guardrailPolicy defines OPTIONAL, composable compliance guardrails that callers
// may attach to lifecycle operations without crippling general Helm SDK behavior.
type guardrailPolicy struct {
	RequireSupportedKubeVersion     bool     `json:"requireSupportedKubeVersion,omitempty"`
	AllowedKinds                    []string `json:"allowedKinds,omitempty"` // e.g. "v1/ConfigMap", "apps/v1/Deployment"
	MaxResources                    int      `json:"maxResources,omitempty"`
	RequireSameResourceSet          bool     `json:"requireSameResourceSet,omitempty"`
	DisallowExternalServiceExposure bool     `json:"disallowExternalServiceExposure,omitempty"`
	DisallowHooks                   bool     `json:"disallowHooks,omitempty"`
	TestHookPolicy                  string   `json:"testHookPolicy,omitempty"` // ALLOW | REJECT | STORE_ONLY_TEST_HOOKS
	DisallowCRDs                    bool     `json:"disallowCrds,omitempty"`
	ExpectedLatestRevision          int      `json:"expectedLatestRevision,omitempty"`
	ExpectedManifestSHA256          string   `json:"expectedManifestSha256,omitempty"`
	ExpectedTargetManifestSHA256    string   `json:"expectedTargetManifestSha256,omitempty"`
	RequireHelmOwnership            bool     `json:"requireHelmOwnership,omitempty"`
	ForbiddenAnnotationKeys         []string `json:"forbiddenAnnotationKeys,omitempty"`
	ForbiddenLabelKeys              []string `json:"forbiddenLabelKeys,omitempty"`
}

const maxForbiddenMetadataPatterns = 128

func validateGuardrailPolicy(policy *guardrailPolicy) error {
	if policy == nil {
		return nil
	}
	if policy.ExpectedManifestSHA256 != "" && !sha256Pattern.MatchString(policy.ExpectedManifestSHA256) {
		return errors.New("expectedManifestSha256 must be a lowercase 64-char SHA-256 hex string")
	}
	if policy.ExpectedTargetManifestSHA256 != "" && !sha256Pattern.MatchString(policy.ExpectedTargetManifestSHA256) {
		return errors.New("expectedTargetManifestSha256 must be a lowercase 64-char SHA-256 hex string")
	}
	if err := validateForbiddenMetadataPatterns(policy.ForbiddenAnnotationKeys, "forbiddenAnnotationKeys"); err != nil {
		return err
	}
	if err := validateForbiddenMetadataPatterns(policy.ForbiddenLabelKeys, "forbiddenLabelKeys"); err != nil {
		return err
	}
	return nil
}

func validateForbiddenMetadataPatterns(patterns []string, fieldName string) error {
	if len(patterns) > maxForbiddenMetadataPatterns {
		return fmt.Errorf("%s exceeds maximum of %d patterns", fieldName, maxForbiddenMetadataPatterns)
	}
	for _, p := range patterns {
		if len(p) == 0 || len(p) > 256 || strings.TrimSpace(p) != p {
			return fmt.Errorf("%s entry must be non-empty, trimmed, and <= 256 bytes", fieldName)
		}
		for _, r := range p {
			if r <= 0x20 || r == 0x7f {
				return fmt.Errorf("%s entry contains whitespace or control characters", fieldName)
			}
		}
		if strings.Contains(p, "*") {
			if !strings.HasSuffix(p, "/*") || len(p) <= 2 || strings.Count(p, "*") != 1 {
				return fmt.Errorf("%s wildcard is only allowed as a trailing '/*' prefix pattern", fieldName)
			}
		}
	}
	return nil
}

func matchesMetadataKeyPattern(key, pattern string) bool {
	if strings.HasSuffix(pattern, "/*") {
		return strings.HasPrefix(key, strings.TrimSuffix(pattern, "*"))
	}
	return key == pattern
}

func checkForbiddenMetadataOnObject(policy *guardrailPolicy, obj *unstructured.Unstructured, resourceDesc, source string) error {
	if policy == nil || obj == nil {
		return nil
	}
	if len(policy.ForbiddenAnnotationKeys) > 0 {
		anns := obj.GetAnnotations()
		if len(anns) > 0 {
			for _, k := range slices.Sorted(maps.Keys(anns)) {
				for _, pat := range policy.ForbiddenAnnotationKeys {
					if matchesMetadataKeyPattern(k, pat) {
						return &policyViolationError{
							message: fmt.Sprintf("%s resource %s carries forbidden annotation key %q", source, resourceDesc, k),
						}
					}
				}
			}
		}
	}
	if len(policy.ForbiddenLabelKeys) > 0 {
		lbls := obj.GetLabels()
		if len(lbls) > 0 {
			for _, k := range slices.Sorted(maps.Keys(lbls)) {
				for _, pat := range policy.ForbiddenLabelKeys {
					if matchesMetadataKeyPattern(k, pat) {
						return &policyViolationError{
							message: fmt.Sprintf("%s resource %s carries forbidden label key %q", source, resourceDesc, k),
						}
					}
				}
			}
		}
	}
	return nil
}

func needsLiveGuardrailCheck(policy *guardrailPolicy) bool {
	return policy != nil && (policy.RequireHelmOwnership || len(policy.ForbiddenAnnotationKeys) > 0 || len(policy.ForbiddenLabelKeys) > 0)
}

type parsedManifestResource struct {
	APIVersion string
	Kind       string
	Namespace  string
	Name       string
	Object     *unstructured.Unstructured
}

func (r parsedManifestResource) gvKind() string {
	return r.APIVersion + "/" + r.Kind
}

func (r parsedManifestResource) identityKey() string {
	return r.APIVersion + "/" + r.Kind + "/" + r.Namespace + "/" + r.Name
}

// parseManifestDocuments parses multi-document Kubernetes YAML cleanly.
func parseManifestDocuments(manifestYAML, defaultNamespace string) ([]parsedManifestResource, error) {
	dec := yaml.NewDecoder(strings.NewReader(manifestYAML))
	var out []parsedManifestResource
	for {
		var node yaml.Node
		err := dec.Decode(&node)
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return nil, fmt.Errorf("invalid manifest YAML: %w", err)
		}
		if node.Kind == 0 || (len(node.Content) == 1 && node.Content[0].Tag == "!!null") {
			continue
		}
		rawYAML, err := yaml.Marshal(&node)
		if err != nil {
			return nil, err
		}
		rawJSON, err := syaml.YAMLToJSON(rawYAML)
		if err != nil {
			return nil, err
		}
		if bytes.Equal(bytes.TrimSpace(rawJSON), []byte("null")) {
			continue
		}
		var fields map[string]any
		if err := json.Unmarshal(rawJSON, &fields); err != nil || fields == nil {
			continue
		}
		obj := &unstructured.Unstructured{Object: fields}
		apiVer := obj.GetAPIVersion()
		kind := obj.GetKind()
		if apiVer == "" || kind == "" {
			continue
		}
		ns := obj.GetNamespace()
		if ns == "" {
			ns = defaultNamespace
		}
		out = append(out, parsedManifestResource{
			APIVersion: apiVer,
			Kind:       kind,
			Namespace:  ns,
			Name:       obj.GetName(),
			Object:     obj,
		})
	}
	return out, nil
}

// checkGuardrailManifest validates rendered Kubernetes resources against an optional GuardrailPolicy.
func checkGuardrailManifest(policy *guardrailPolicy, manifestYAML, defaultNamespace string, hasHooks bool, hasCRDs bool) ([]parsedManifestResource, error) {
	resources, err := parseManifestDocuments(manifestYAML, defaultNamespace)
	if err != nil {
		return nil, err
	}
	if policy == nil {
		return resources, nil
	}
	if policy.DisallowCRDs && hasCRDs {
		return nil, errors.New("policy forbids chart CRDs")
	}
	testHookPolicy := strings.ToUpper(strings.TrimSpace(policy.TestHookPolicy))
	switch testHookPolicy {
	case "", "ALLOW", "REJECT", "STORE_ONLY_TEST_HOOKS":
	default:
		return nil, errors.New("unsupported testHookPolicy value")
	}
	if policy.DisallowHooks && hasHooks {
		return nil, errors.New("policy forbids chart hooks")
	}
	if testHookPolicy == "REJECT" && hasHooks {
		return nil, errors.New("policy forbids chart hooks (testHookPolicy=REJECT)")
	}
	if policy.MaxResources > 0 && len(resources) > policy.MaxResources {
		return nil, fmt.Errorf("resource count %d exceeds policy maxResources %d", len(resources), policy.MaxResources)
	}
	allowed := map[string]bool{}
	for _, k := range policy.AllowedKinds {
		allowed[k] = true
	}
	for _, res := range resources {
		if len(allowed) > 0 && !allowed[res.gvKind()] {
			return nil, fmt.Errorf("resource %s (%s) is not permitted by allowedKinds policy", res.gvKind(), res.Name)
		}
		if policy.DisallowExternalServiceExposure && res.APIVersion == "v1" && res.Kind == "Service" {
			if err := checkServiceNoExternalExposure(res.Object); err != nil {
				return nil, err
			}
		}
		if err := checkForbiddenMetadataOnObject(policy, res.Object, res.gvKind()+"/"+res.Name, "rendered"); err != nil {
			return nil, err
		}
	}
	return resources, nil
}

func checkServiceNoExternalExposure(obj *unstructured.Unstructured) error {
	raw, err := json.Marshal(obj.Object)
	if err != nil {
		return errors.New("invalid Service manifest")
	}
	var svc corev1.Service
	if err := json.Unmarshal(raw, &svc); err != nil {
		return errors.New("invalid Service manifest")
	}
	if svc.Spec.Type != "" && svc.Spec.Type != corev1.ServiceTypeClusterIP {
		return fmt.Errorf("service %s uses disallowed type %s", svc.Name, svc.Spec.Type)
	}
	if len(svc.Spec.ExternalIPs) > 0 || svc.Spec.ExternalName != "" || svc.Spec.LoadBalancerIP != "" ||
		svc.Spec.LoadBalancerClass != nil || len(svc.Spec.LoadBalancerSourceRanges) > 0 ||
		svc.Spec.HealthCheckNodePort != 0 {
		return fmt.Errorf("service %s configures external exposure fields forbidden by policy", svc.Name)
	}
	for _, p := range svc.Spec.Ports {
		if p.NodePort != 0 {
			return fmt.Errorf("service %s specifies nodePort forbidden by policy", svc.Name)
		}
	}
	return nil
}

func checkSameResourceSet(prior, next []parsedManifestResource) error {
	if len(prior) != len(next) {
		return errors.New("resource set size changed; policy requires identical resource identities")
	}
	oldSet := make([]string, len(prior))
	newSet := make([]string, len(next))
	for i, r := range prior {
		oldSet[i] = r.identityKey()
	}
	for i, r := range next {
		newSet[i] = r.identityKey()
	}
	slices.Sort(oldSet)
	slices.Sort(newSet)
	if !slices.Equal(oldSet, newSet) {
		return errors.New("resource identities changed; policy requires identical resource set")
	}
	return nil
}

// stableObjectProjection strips volatile server/controller-managed fields
// (including deployment.kubernetes.io/revision!) so plan pinning and readback
// verification are resilient to normal Kubernetes controller chatter.
func stableObjectProjection(obj *unstructured.Unstructured) map[string]any {
	if obj == nil {
		return nil
	}
	cp := obj.DeepCopy().Object
	delete(cp, "status")
	if metaMap, ok := cp["metadata"].(map[string]any); ok {
		for _, k := range []string{"resourceVersion", "generation", "managedFields", "creationTimestamp", "selfLink"} {
			delete(metaMap, k)
		}
		if ann, ok := metaMap["annotations"].(map[string]any); ok {
			annCopy := maps.Clone(ann)
			// Real Kubernetes deployment-controller updates this annotation asynchronously
			// after every Deployment rollout/image update!
			delete(annCopy, "deployment.kubernetes.io/revision")
			delete(annCopy, "kubectl.kubernetes.io/last-applied-configuration")
			if len(annCopy) == 0 {
				delete(metaMap, "annotations")
			} else {
				metaMap["annotations"] = annCopy
			}
		}
	}
	return cp
}

// computeStablePlanFingerprint pins a server-side upgrade preview plan using
// resource action/UID/metadata.generation (NOT status-volatile resourceVersion!),
// release revision, chart/values/manifest/hooks digests, fieldManager,
// forceConflicts, effective hook-disable state, and skipCRDs.
func computeStablePlanFingerprint(
	namespace, releaseName string,
	prevRev int,
	prevManifestSHA, targetManifestSHA, chartSHA, valuesSHA, hooksSHA, fieldManager string,
	forceConflicts, effectiveDisableHooks, skipCRDs bool,
	resources []planPinResource,
) string {
	payload := map[string]any{
		"namespace":        namespace,
		"releaseName":      releaseName,
		"previousRevision": prevRev,
		"previousManifest": prevManifestSHA,
		"targetManifest":   targetManifestSHA,
		"chartSha256":      chartSHA,
		"valuesSha256":     valuesSHA,
		"hooksSha256":      hooksSHA,
		"fieldManager":     fieldManager,
		"forceConflicts":   forceConflicts,
		"disableHooks":     effectiveDisableHooks,
		"skipCrds":         skipCRDs,
		"resources":        resources,
	}
	raw, _ := json.Marshal(payload)
	return sha256Hex(raw)
}

func computeValuesDigest(vals map[string]any) string {
	if len(vals) == 0 {
		return sha256Hex([]byte("{}"))
	}
	raw, err := json.Marshal(vals)
	if err != nil {
		return ""
	}
	return sha256Hex(raw)
}

func computeHooksDigest(hooks []*v1release.Hook) string {
	type hookDigestEntry struct {
		Name           string   `json:"name"`
		Kind           string   `json:"kind"`
		Path           string   `json:"path"`
		Weight         int      `json:"weight"`
		Events         []string `json:"events"`
		DeletePolicies []string `json:"deletePolicies,omitempty"`
		Manifest       string   `json:"manifest"`
	}
	entries := make([]hookDigestEntry, 0, len(hooks))
	for _, h := range hooks {
		if h == nil {
			continue
		}
		events := make([]string, 0, len(h.Events))
		for _, ev := range h.Events {
			events = append(events, string(ev))
		}
		slices.Sort(events)
		delPolicies := make([]string, 0, len(h.DeletePolicies))
		for _, dp := range h.DeletePolicies {
			delPolicies = append(delPolicies, string(dp))
		}
		slices.Sort(delPolicies)
		entries = append(entries, hookDigestEntry{
			Name:           h.Name,
			Kind:           h.Kind,
			Path:           h.Path,
			Weight:         h.Weight,
			Events:         events,
			DeletePolicies: delPolicies,
			Manifest:       h.Manifest,
		})
	}
	slices.SortFunc(entries, func(a, b hookDigestEntry) int {
		for _, pair := range [][2]string{{a.Path, b.Path}, {a.Kind, b.Kind}, {a.Name, b.Name}, {a.Manifest, b.Manifest}} {
			if c := strings.Compare(pair[0], pair[1]); c != 0 {
				return c
			}
		}
		return a.Weight - b.Weight
	})
	raw, _ := json.Marshal(entries)
	return sha256Hex(raw)
}

type planPinResource struct {
	APIVersion string `json:"apiVersion"`
	Kind       string `json:"kind"`
	Namespace  string `json:"namespace"`
	Name       string `json:"name"`
	Action     string `json:"action"`
	Absent     bool   `json:"absent,omitempty"`
	UID        string `json:"uid,omitempty"`
	Generation int64  `json:"generation,omitempty"`
}

type policyViolationError struct {
	message string
}

func (e *policyViolationError) Error() string { return e.message }

type guardrailAbortError struct {
	code    string
	message string
	details map[string]string
}

func (e *guardrailAbortError) Error() string { return e.message }

type approvedPlanBinding struct {
	manifestSHA string
	hooksSHA    string
}

// guardrailPostRenderer enforces manifest/hook guardrails inside Helm's render
// phase — strictly BEFORE CreateNamespace, replaceRelease, history trimming, or
// any storage/cluster mutation.
type guardrailPostRenderer struct {
	inner       postrenderer.PostRenderer
	declarative *declarativePostRenderer
	skipHooks   bool
	namespace   string
	hasCRDs     bool
	guardrails  *guardrailPolicy
}

func (g *guardrailPostRenderer) Run(renderedManifests *bytes.Buffer) (*bytes.Buffer, error) {
	out := renderedManifests
	if g.declarative != nil {
		var err error
		out, err = g.declarative.runDocuments(renderedManifests, g.skipHooks)
		if err != nil {
			return nil, &guardrailAbortError{code: "RENDER_ERROR", message: "Post-renderer failed."}
		}
	} else if g.inner != nil {
		var err error
		out, err = g.inner.Run(renderedManifests)
		if err != nil {
			return nil, &guardrailAbortError{code: "RENDER_ERROR", message: "Post-renderer failed."}
		}
	}
	hooks, manifests, err := releaseutil.SortManifests(
		map[string]string{"rendered.yaml": out.String()},
		nil,
		releaseutil.InstallOrder,
	)
	if err != nil {
		return nil, &guardrailAbortError{
			code:    "POLICY_VIOLATION",
			message: "Could not parse rendered manifest for guardrail validation.",
		}
	}
	parts := make([]string, 0, len(manifests))
	for _, m := range manifests {
		parts = append(parts, m.Content)
	}
	manifestYAML := strings.Join(parts, "\n---\n")
	if _, gerr := checkGuardrailManifest(g.guardrails, manifestYAML, g.namespace, len(hooks) > 0, g.hasCRDs); gerr != nil {
		return nil, &guardrailAbortError{code: "POLICY_VIOLATION", message: gerr.Error()}
	}
	if herr := checkGuardrailHooks(g.guardrails, hooks, g.namespace); herr != nil {
		return nil, &guardrailAbortError{code: "POLICY_VIOLATION", message: herr.Error()}
	}
	return out, nil
}

func needsLiveForbiddenMetadataCheck(policy *guardrailPolicy) bool {
	return policy != nil && (len(policy.ForbiddenAnnotationKeys) > 0 || len(policy.ForbiddenLabelKeys) > 0)
}

func selectHooksByEvents(hooks []*v1release.Hook, events ...v1release.HookEvent) []*v1release.Hook {
	if len(hooks) == 0 || len(events) == 0 {
		return nil
	}
	out := make([]*v1release.Hook, 0, len(hooks))
	for _, h := range hooks {
		if h == nil {
			continue
		}
		for _, ev := range h.Events {
			if slices.Contains(events, ev) {
				out = append(out, h)
				break
			}
		}
	}
	return out
}

// parseHookDocuments parses all non-empty Helm hook manifests into deduplicated resource docs.
func parseHookDocuments(hooks []*v1release.Hook, defaultNamespace string) ([]parsedManifestResource, error) {
	var all []parsedManifestResource
	for _, h := range hooks {
		if h == nil || strings.TrimSpace(h.Manifest) == "" {
			continue
		}
		docs, err := parseManifestDocuments(h.Manifest, defaultNamespace)
		if err != nil {
			return nil, fmt.Errorf("could not parse hook %q manifest for guardrail validation", h.Name)
		}
		all = mergeResourceDocs(all, docs)
	}
	return all, nil
}

// checkGuardrailHooks enforces forbiddenAnnotationKeys and forbiddenLabelKeys
// on Helm hook manifests before any cluster write or hook execution.
func checkGuardrailHooks(policy *guardrailPolicy, hooks []*v1release.Hook, defaultNamespace string) error {
	if !needsLiveForbiddenMetadataCheck(policy) {
		return nil
	}
	for _, h := range hooks {
		if h == nil || strings.TrimSpace(h.Manifest) == "" {
			continue
		}
		docs, err := parseManifestDocuments(h.Manifest, defaultNamespace)
		if err != nil {
			return fmt.Errorf("could not parse hook %q manifest for guardrail validation", h.Name)
		}
		for _, doc := range docs {
			if err := checkForbiddenMetadataOnObject(policy, doc.Object, "hook "+doc.gvKind()+"/"+doc.Name, "rendered"); err != nil {
				return err
			}
		}
	}
	return nil
}

// mergeResourceDocs merges two resource slices deduplicated by Kubernetes identityKey(),
// ensuring live guardrail checks cover both modified/created and about-to-be-deleted objects.
func mergeResourceDocs(a, b []parsedManifestResource) []parsedManifestResource {
	if len(a) == 0 {
		return b
	}
	if len(b) == 0 {
		return a
	}
	seen := make(map[string]struct{}, len(a)+len(b))
	out := make([]parsedManifestResource, 0, len(a)+len(b))
	for _, d := range a {
		k := d.identityKey()
		if _, exists := seen[k]; !exists {
			seen[k] = struct{}{}
			out = append(out, d)
		}
	}
	for _, d := range b {
		k := d.identityKey()
		if _, exists := seen[k]; !exists {
			seen[k] = struct{}{}
			out = append(out, d)
		}
	}
	return out
}

// guardedStorageDriver validates the exact final rendered release inside Helm's
// first persistent storage write (Create), closing TOCTOU windows between
// preflight/preview renders and the actual execution render (e.g. live lookup
// or cluster capability drift) with zero persisted writes or history deletions
// on rejection. When rollbackOnFailure triggers after the primary write succeeded,
// the secondary rollback Create is separately bound to the exact recoverable
// prior successful release digest so automatic recovery is not blocked by the
// upgrade target plan digest.
type guardedStorageDriver struct {
	mu                  sync.Mutex
	inner               driver.Driver
	namespace           string
	releaseName         string
	hasCRDs             bool
	disableHooks        bool
	primaryHookEvents   []v1release.HookEvent
	rollbackHookEvents  []v1release.HookEvent
	guardrails          *guardrailPolicy
	hasPrior            bool
	priorDocs           []parsedManifestResource
	primaryDocs         []parsedManifestResource
	approved            *approvedPlanBinding
	maxHistory          int
	checkOwner          func([]parsedManifestResource) error
	checkHookLive       func([]parsedManifestResource) error
	allowRollback       bool
	rollbackManifestSHA string
	rollbackHooksSHA    string
	primaryCreated      bool
}

func (d *guardedStorageDriver) Name() string                             { return d.inner.Name() }
func (d *guardedStorageDriver) Get(key string) (release.Releaser, error) { return d.inner.Get(key) }
func (d *guardedStorageDriver) List(filter func(release.Releaser) bool) ([]release.Releaser, error) {
	return d.inner.List(filter)
}
func (d *guardedStorageDriver) Query(labels map[string]string) ([]release.Releaser, error) {
	return d.inner.Query(labels)
}
func (d *guardedStorageDriver) Update(key string, r release.Releaser) error {
	return d.inner.Update(key, r)
}
func (d *guardedStorageDriver) Delete(key string) (release.Releaser, error) {
	return d.inner.Delete(key)
}

func (d *guardedStorageDriver) persistCreate(key string, r release.Releaser) error {
	if d.maxHistory > 0 {
		// Trim history using official Helm Storage semantics strictly AFTER
		// all guardrail and approved-plan validations succeeded.
		s := storage.Init(d.inner)
		s.MaxHistory = d.maxHistory
		s.SetLogger(slog.NewTextHandler(io.Discard, nil))
		return s.Create(r)
	}
	return d.inner.Create(key, r)
}

func (d *guardedStorageDriver) Create(key string, r release.Releaser) error {
	d.mu.Lock()
	defer d.mu.Unlock()

	v1Rel, ok := r.(*v1release.Release)
	if !ok || v1Rel == nil {
		return &guardrailAbortError{
			code:    "INTERNAL_ERROR",
			message: "Unexpected Helm release object during guardrail verification.",
		}
	}

	actualManifestSHA := sha256Hex([]byte(v1Rel.Manifest))
	actualHooksSHA := computeHooksDigest(v1Rel.Hooks)

	// Secondary Create after primary upgrade write succeeded: only allowed for
	// automatic rollbackOnFailure restoring the exact prior successful release,
	// while re-enforcing manifest, hook, and live-object guardrails before any
	// rollback release persistence or pre-rollback hook deletion occurs.
	if d.primaryCreated {
		if !d.allowRollback || actualManifestSHA != d.rollbackManifestSHA || actualHooksSHA != d.rollbackHooksSHA {
			return &guardrailAbortError{
				code:    "PLAN_STALE",
				message: "Rollback release manifest or hooks did not match the expected prior successful release.",
				details: map[string]string{
					"expectedManifestSha256": d.rollbackManifestSHA,
					"actualManifestSha256":   actualManifestSHA,
				},
			}
		}
		if d.guardrails != nil {
			rbDocs, gerr := checkGuardrailManifest(d.guardrails, v1Rel.Manifest, d.namespace, len(v1Rel.Hooks) > 0, false)
			if gerr != nil {
				return &guardrailAbortError{code: "POLICY_VIOLATION", message: gerr.Error()}
			}
			if herr := checkGuardrailHooks(d.guardrails, v1Rel.Hooks, d.namespace); herr != nil {
				return &guardrailAbortError{code: "POLICY_VIOLATION", message: herr.Error()}
			}
			if needsLiveGuardrailCheck(d.guardrails) && d.checkOwner != nil {
				liveDocs := mergeResourceDocs(d.primaryDocs, rbDocs)
				if oerr := d.checkOwner(liveDocs); oerr != nil {
					var pve *policyViolationError
					if errors.As(oerr, &pve) {
						return &guardrailAbortError{code: "POLICY_VIOLATION", message: pve.Error()}
					}
					return oerr
				}
			}
			if !d.disableHooks && needsLiveForbiddenMetadataCheck(d.guardrails) && d.checkHookLive != nil && len(v1Rel.Hooks) > 0 {
				liveHooks := v1Rel.Hooks
				if len(d.rollbackHookEvents) > 0 {
					liveHooks = selectHooksByEvents(v1Rel.Hooks, d.rollbackHookEvents...)
				}
				if len(liveHooks) > 0 {
					hookDocs, perr := parseHookDocuments(liveHooks, d.namespace)
					if perr != nil {
						return &guardrailAbortError{code: "POLICY_VIOLATION", message: perr.Error()}
					}
					if oerr := d.checkHookLive(hookDocs); oerr != nil {
						var pve *policyViolationError
						if errors.As(oerr, &pve) {
							return &guardrailAbortError{code: "POLICY_VIOLATION", message: pve.Error()}
						}
						return oerr
					}
				}
			}
		}
		return d.persistCreate(key, r)
	}

	if d.approved != nil {
		if actualManifestSHA != d.approved.manifestSHA || actualHooksSHA != d.approved.hooksSHA {
			return &guardrailAbortError{
				code:    "PLAN_STALE",
				message: "Rendered release manifest or hooks changed after plan approval; no writes were persisted.",
				details: map[string]string{
					"expectedManifestSha256": d.approved.manifestSHA,
					"actualManifestSha256":   actualManifestSHA,
				},
			}
		}
	}
	var primaryDocs []parsedManifestResource
	if d.guardrails != nil {
		nextDocs, gerr := checkGuardrailManifest(d.guardrails, v1Rel.Manifest, d.namespace, len(v1Rel.Hooks) > 0, d.hasCRDs)
		if gerr != nil {
			return &guardrailAbortError{code: "POLICY_VIOLATION", message: gerr.Error()}
		}
		primaryDocs = nextDocs
		if herr := checkGuardrailHooks(d.guardrails, v1Rel.Hooks, d.namespace); herr != nil {
			return &guardrailAbortError{code: "POLICY_VIOLATION", message: herr.Error()}
		}
		if d.hasPrior && d.guardrails.RequireSameResourceSet {
			if err := checkSameResourceSet(d.priorDocs, nextDocs); err != nil {
				return &guardrailAbortError{code: "POLICY_VIOLATION", message: err.Error()}
			}
		}
		if needsLiveGuardrailCheck(d.guardrails) && d.checkOwner != nil {
			liveDocs := nextDocs
			if d.hasPrior {
				liveDocs = mergeResourceDocs(d.priorDocs, nextDocs)
			}
			if oerr := d.checkOwner(liveDocs); oerr != nil {
				var pve *policyViolationError
				if errors.As(oerr, &pve) {
					return &guardrailAbortError{code: "POLICY_VIOLATION", message: pve.Error()}
				}
				return oerr
			}
		}
		if !d.disableHooks && needsLiveForbiddenMetadataCheck(d.guardrails) && d.checkHookLive != nil && len(v1Rel.Hooks) > 0 {
			liveHooks := v1Rel.Hooks
			if len(d.primaryHookEvents) > 0 {
				liveHooks = selectHooksByEvents(v1Rel.Hooks, d.primaryHookEvents...)
			}
			if len(liveHooks) > 0 {
				hookDocs, perr := parseHookDocuments(liveHooks, d.namespace)
				if perr != nil {
					return &guardrailAbortError{code: "POLICY_VIOLATION", message: perr.Error()}
				}
				if oerr := d.checkHookLive(hookDocs); oerr != nil {
					var pve *policyViolationError
					if errors.As(oerr, &pve) {
						return &guardrailAbortError{code: "POLICY_VIOLATION", message: pve.Error()}
					}
					return oerr
				}
			}
		}
	}
	if err := d.persistCreate(key, r); err != nil {
		return err
	}
	d.primaryDocs = primaryDocs
	d.primaryCreated = true
	return nil
}

func checkLiveForbiddenMetadataOnObjects(ctx context.Context, dyn dynamic.Interface, mapper apimeta.RESTMapper, docs []parsedManifestResource, policy *guardrailPolicy) error {
	if !needsLiveForbiddenMetadataCheck(policy) {
		return nil
	}
	for _, doc := range docs {
		gv, err := schema.ParseGroupVersion(doc.APIVersion)
		if err != nil {
			return err
		}
		mapping, err := mapper.RESTMapping(schema.GroupKind{Group: gv.Group, Kind: doc.Kind}, gv.Version)
		if err != nil {
			return err
		}
		var obj *unstructured.Unstructured
		if mapping.Scope.Name() == "namespace" {
			obj, err = dyn.Resource(mapping.Resource).Namespace(doc.Namespace).Get(ctx, doc.Name, metav1.GetOptions{})
		} else {
			obj, err = dyn.Resource(mapping.Resource).Get(ctx, doc.Name, metav1.GetOptions{})
		}
		if apierrors.IsNotFound(err) {
			continue
		}
		if err != nil {
			return err
		}
		if err := checkForbiddenMetadataOnObject(policy, obj, "hook "+doc.gvKind()+"/"+doc.Name, "existing cluster"); err != nil {
			return err
		}
	}
	return nil
}

func checkLiveGuardrailsOnObjects(ctx context.Context, dyn dynamic.Interface, mapper apimeta.RESTMapper, docs []parsedManifestResource, releaseName, namespace string, policy *guardrailPolicy) error {
	if !needsLiveGuardrailCheck(policy) {
		return nil
	}
	for _, doc := range docs {
		gv, err := schema.ParseGroupVersion(doc.APIVersion)
		if err != nil {
			return err
		}
		mapping, err := mapper.RESTMapping(schema.GroupKind{Group: gv.Group, Kind: doc.Kind}, gv.Version)
		if err != nil {
			return err
		}
		var obj *unstructured.Unstructured
		if mapping.Scope.Name() == "namespace" {
			obj, err = dyn.Resource(mapping.Resource).Namespace(doc.Namespace).Get(ctx, doc.Name, metav1.GetOptions{})
		} else {
			obj, err = dyn.Resource(mapping.Resource).Get(ctx, doc.Name, metav1.GetOptions{})
		}
		if apierrors.IsNotFound(err) {
			continue
		}
		if err != nil {
			return err
		}
		if policy.RequireHelmOwnership && !hasHelmOwnership(obj, releaseName, namespace) {
			return &policyViolationError{
				message: fmt.Sprintf("existing resource %s/%s lacks Helm ownership for release %s/%s", doc.gvKind(), doc.Name, namespace, releaseName),
			}
		}
		if err := checkForbiddenMetadataOnObject(policy, obj, doc.gvKind()+"/"+doc.Name, "existing cluster"); err != nil {
			return err
		}
	}
	return nil
}

func hasHelmOwnership(obj *unstructured.Unstructured, releaseName, namespace string) bool {
	if obj == nil {
		return false
	}
	labels := obj.GetLabels()
	anns := obj.GetAnnotations()
	return labels["app.kubernetes.io/managed-by"] == "Helm" &&
		anns["meta.helm.sh/release-name"] == releaseName &&
		anns["meta.helm.sh/release-namespace"] == namespace
}

func diffObjectFieldCount(a, b any) int {
	if reflect.DeepEqual(a, b) {
		return 0
	}
	ma, okA := a.(map[string]any)
	mb, okB := b.(map[string]any)
	if okA && okB {
		keys := map[string]struct{}{}
		for k := range ma {
			keys[k] = struct{}{}
		}
		for k := range mb {
			keys[k] = struct{}{}
		}
		count := 0
		for k := range keys {
			count += diffObjectFieldCount(ma[k], mb[k])
		}
		return count
	}
	return 1
}
