// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"maps"
	"reflect"
	"slices"
	"strings"

	yaml "go.yaml.in/yaml/v3"
	corev1 "k8s.io/api/core/v1"
	"k8s.io/apimachinery/pkg/apis/meta/v1/unstructured"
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
	if policy.DisallowHooks && hasHooks {
		return nil, errors.New("policy forbids chart hooks")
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
// resource UID, metadata.generation (NOT status-volatile resourceVersion!),
// release revision, chart/values/manifest digests, and fieldManager.
func computeStablePlanFingerprint(
	namespace, releaseName string,
	prevRev int,
	prevManifestSHA, targetManifestSHA, fieldManager string,
	resources []planPinResource,
) string {
	payload := map[string]any{
		"namespace":        namespace,
		"releaseName":      releaseName,
		"previousRevision": prevRev,
		"previousManifest": prevManifestSHA,
		"targetManifest":   targetManifestSHA,
		"fieldManager":     fieldManager,
		"resources":        resources,
	}
	raw, _ := json.Marshal(payload)
	return sha256Hex(raw)
}

type planPinResource struct {
	APIVersion string `json:"apiVersion"`
	Kind       string `json:"kind"`
	Namespace  string `json:"namespace"`
	Name       string `json:"name"`
	UID        string `json:"uid"`
	Generation int64  `json:"generation"`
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
