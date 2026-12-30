// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"maps"
	"path"
	"slices"
	"strings"

	jsonpatch "github.com/evanphx/json-patch/v5"
	yaml "go.yaml.in/yaml/v3"
	"helm.sh/helm/v4/pkg/action"
	"helm.sh/helm/v4/pkg/postrenderer"
	syaml "sigs.k8s.io/yaml"
)

const (
	maxPostRenderRules  = 128
	maxPostRenderOutput = 8 << 20
)

type imageRewriteRule struct {
	FromPrefix string `json:"fromPrefix"`
	ToPrefix   string `json:"toPrefix"`
}

type manifestPatchTarget struct {
	APIVersion string `json:"apiVersion,omitempty"`
	Kind       string `json:"kind,omitempty"`
	Namespace  string `json:"namespace,omitempty"`
	Name       string `json:"name,omitempty"`
}

type manifestPatchRule struct {
	Target    manifestPatchTarget `json:"target,omitempty"`
	PatchJSON string              `json:"patchJson"`
}

type postRendererSpec struct {
	Strategy             string              `json:"strategy,omitempty"` // COMBINED (default) | SEPARATE | NO_HOOKS
	AddLabels            map[string]string   `json:"addLabels,omitempty"`
	AddAnnotations       map[string]string   `json:"addAnnotations,omitempty"`
	AddPodTemplateLabels map[string]string   `json:"addPodTemplateLabels,omitempty"`
	AddPodTemplateAnnot  map[string]string   `json:"addPodTemplateAnnotations,omitempty"`
	ImageRegistryPrefix  string              `json:"imageRegistryPrefix,omitempty"`
	ImageRewrites        []imageRewriteRule  `json:"imageRewrites,omitempty"`
	MergePatches         []manifestPatchRule `json:"mergePatches,omitempty"`
	JSONPatches          []manifestPatchRule `json:"jsonPatches,omitempty"`
}

func parsePostRenderStrategy(raw string) (action.PostRenderStrategy, error) {
	switch strings.ToUpper(strings.TrimSpace(raw)) {
	case "", "COMBINED":
		return action.PostRenderStrategyCombined, nil
	case "SEPARATE":
		return action.PostRenderStrategySeparate, nil
	case "NO_HOOKS", "NOHOOKS":
		return action.PostRenderStrategyNoHooks, nil
	default:
		return "", errors.New("unsupported postRenderStrategy")
	}
}

type declarativePostRenderer struct {
	spec          *postRendererSpec
	compiledJSON  []compiledJSONPatch
	compiledMerge []compiledMergePatch
}

type compiledJSONPatch struct {
	target manifestPatchTarget
	patch  jsonpatch.Patch
}

type compiledMergePatch struct {
	target manifestPatchTarget
	raw    []byte
}

var _ postrenderer.PostRenderer = (*declarativePostRenderer)(nil)

func newDeclarativePostRenderer(spec *postRendererSpec) (*declarativePostRenderer, action.PostRenderStrategy, error) {
	if spec == nil {
		return nil, action.PostRenderStrategyCombined, nil
	}
	strat, err := parsePostRenderStrategy(spec.Strategy)
	if err != nil {
		return nil, "", err
	}
	totalRules := len(spec.AddLabels) + len(spec.AddAnnotations) + len(spec.AddPodTemplateLabels) +
		len(spec.AddPodTemplateAnnot) + len(spec.ImageRewrites) + len(spec.MergePatches) + len(spec.JSONPatches)
	if totalRules > maxPostRenderRules {
		return nil, "", errors.New("postRenderer rule count exceeds limit")
	}
	for _, r := range spec.ImageRewrites {
		if strings.TrimSpace(r.FromPrefix) == "" {
			return nil, "", errors.New("imageRewrite.fromPrefix is required")
		}
	}
	pr := &declarativePostRenderer{spec: spec}
	for _, mp := range spec.MergePatches {
		raw := bytes.TrimSpace([]byte(mp.PatchJSON))
		if len(raw) == 0 || !json.Valid(raw) {
			return nil, "", errors.New("invalid mergePatch JSON")
		}
		pr.compiledMerge = append(pr.compiledMerge, compiledMergePatch{target: mp.Target, raw: raw})
	}
	for _, jp := range spec.JSONPatches {
		raw := bytes.TrimSpace([]byte(jp.PatchJSON))
		if len(raw) == 0 {
			return nil, "", errors.New("invalid jsonPatch JSON")
		}
		decoded, err := jsonpatch.DecodePatch(raw)
		if err != nil {
			return nil, "", fmt.Errorf("invalid RFC 6902 jsonPatch: %w", err)
		}
		pr.compiledJSON = append(pr.compiledJSON, compiledJSONPatch{target: jp.Target, patch: decoded})
	}
	return pr, strat, nil
}

func (p *declarativePostRenderer) Run(renderedManifests *bytes.Buffer) (*bytes.Buffer, error) {
	return p.runDocuments(renderedManifests, false)
}

func (p *declarativePostRenderer) runDocuments(renderedManifests *bytes.Buffer, skipHooks bool) (*bytes.Buffer, error) {
	if renderedManifests == nil || renderedManifests.Len() == 0 {
		return bytes.NewBuffer(nil), nil
	}
	dec := yaml.NewDecoder(bytes.NewReader(renderedManifests.Bytes()))
	var out bytes.Buffer
	docIndex := 0
	for {
		var node yaml.Node
		err := dec.Decode(&node)
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return nil, fmt.Errorf("post-renderer failed to parse manifest YAML: %w", err)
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
			return nil, fmt.Errorf("post-renderer failed to convert manifest YAML to JSON: %w", err)
		}
		if bytes.Equal(bytes.TrimSpace(rawJSON), []byte("null")) {
			continue
		}
		obj, err := decodeJSONObjectWithNumbers(rawJSON)
		if err != nil {
			return nil, fmt.Errorf("post-renderer requires YAML mapping documents: %w", err)
		}
		var finalYAML []byte
		if skipHooks && hasHelmHookAnnotation(obj) {
			finalYAML = rawYAML
		} else {
			transformed, changed, err := p.transformDocument(obj)
			if err != nil {
				return nil, err
			}
			if !changed {
				finalYAML = rawYAML
			} else {
				finalYAML, err = marshalJSONObjectAsYAMLPreservingNumbers(transformed)
				if err != nil {
					return nil, err
				}
			}
		}
		if out.Len()+len(finalYAML)+8 > maxPostRenderOutput {
			return nil, errors.New("post-rendered output exceeds 8 MiB limit")
		}
		if docIndex > 0 {
			out.WriteString("---\n")
		}
		out.Write(finalYAML)
		if !bytes.HasSuffix(finalYAML, []byte("\n")) {
			out.WriteByte('\n')
		}
		docIndex++
	}
	return &out, nil
}

func hasHelmHookAnnotation(obj map[string]any) bool {
	metaMap, ok := obj["metadata"].(map[string]any)
	if !ok || metaMap == nil {
		return false
	}
	anns, ok := metaMap["annotations"].(map[string]any)
	if !ok || anns == nil {
		return false
	}
	v, ok := anns["helm.sh/hook"]
	return ok && strings.TrimSpace(fmt.Sprint(v)) != ""
}

func decodeJSONObjectWithNumbers(data []byte) (map[string]any, error) {
	dec := json.NewDecoder(bytes.NewReader(data))
	dec.UseNumber()
	var obj map[string]any
	if err := dec.Decode(&obj); err != nil {
		return nil, err
	}
	if obj == nil {
		return nil, errors.New("YAML document is not a mapping object")
	}
	return obj, nil
}

func marshalJSONObjectAsYAMLPreservingNumbers(obj map[string]any) ([]byte, error) {
	encoded, err := json.Marshal(obj)
	if err != nil {
		return nil, err
	}
	return syaml.JSONToYAML(encoded)
}

func (p *declarativePostRenderer) transformDocument(obj map[string]any) (map[string]any, bool, error) {
	// Preserve Helm v4's internal filename annotation across user patches.
	const helmFilenameAnn = "postrenderer.helm.sh/postrender-filename"
	origFilename := ""
	if metaMap, ok := obj["metadata"].(map[string]any); ok {
		if anns, ok := metaMap["annotations"].(map[string]any); ok {
			if fn, ok := anns[helmFilenameAnn].(string); ok {
				origFilename = fn
			}
		}
	}

	changed := false
	if len(p.spec.AddLabels) > 0 {
		ensureStringMapField(ensureMapField(obj, "metadata"), "labels", p.spec.AddLabels)
		changed = true
	}
	if len(p.spec.AddAnnotations) > 0 {
		ensureStringMapField(ensureMapField(obj, "metadata"), "annotations", p.spec.AddAnnotations)
		changed = true
	}
	if len(p.spec.AddPodTemplateLabels) > 0 || len(p.spec.AddPodTemplateAnnot) > 0 {
		if p.applyPodTemplateMetadata(obj) {
			changed = true
		}
	}
	if p.spec.ImageRegistryPrefix != "" || len(p.spec.ImageRewrites) > 0 {
		if p.rewriteImages(obj) {
			changed = true
		}
	}

	for _, mp := range p.compiledMerge {
		if !matchesPatchTarget(obj, mp.target) {
			continue
		}
		curJSON, err := json.Marshal(obj)
		if err != nil {
			return nil, false, err
		}
		mergedJSON, err := jsonpatch.MergePatch(curJSON, mp.raw)
		if err != nil {
			return nil, false, fmt.Errorf("post-renderer mergePatch failed: %w", err)
		}
		next, err := decodeJSONObjectWithNumbers(mergedJSON)
		if err != nil {
			return nil, false, err
		}
		obj = next
		changed = true
	}
	for _, jp := range p.compiledJSON {
		if !matchesPatchTarget(obj, jp.target) {
			continue
		}
		curJSON, err := json.Marshal(obj)
		if err != nil {
			return nil, false, err
		}
		patchedJSON, err := jp.patch.Apply(curJSON)
		if err != nil {
			return nil, false, fmt.Errorf("post-renderer jsonPatch failed: %w", err)
		}
		next, err := decodeJSONObjectWithNumbers(patchedJSON)
		if err != nil {
			return nil, false, err
		}
		obj = next
		changed = true
	}

	if changed && origFilename != "" {
		metaMap := ensureMapField(obj, "metadata")
		anns := ensureMapField(metaMap, "annotations")
		anns[helmFilenameAnn] = origFilename
	}
	return obj, changed, nil
}

func matchesPatchTarget(obj map[string]any, target manifestPatchTarget) bool {
	if target.APIVersion != "" && fmt.Sprint(obj["apiVersion"]) != target.APIVersion {
		return false
	}
	if target.Kind != "" && fmt.Sprint(obj["kind"]) != target.Kind {
		return false
	}
	metaMap, _ := obj["metadata"].(map[string]any)
	if target.Name != "" {
		if metaMap == nil || fmt.Sprint(metaMap["name"]) != target.Name {
			return false
		}
	}
	if target.Namespace != "" {
		if metaMap == nil || fmt.Sprint(metaMap["namespace"]) != target.Namespace {
			return false
		}
	}
	return true
}

func ensureMapField(parent map[string]any, key string) map[string]any {
	if existing, ok := parent[key].(map[string]any); ok && existing != nil {
		return existing
	}
	m := map[string]any{}
	parent[key] = m
	return m
}

func ensureStringMapField(parent map[string]any, key string, additions map[string]string) {
	m := ensureMapField(parent, key)
	for _, k := range slices.Sorted(maps.Keys(additions)) {
		m[k] = additions[k]
	}
}

func (p *declarativePostRenderer) applyPodTemplateMetadata(obj map[string]any) bool {
	tpl := findPodTemplateMap(obj)
	if tpl == nil {
		return false
	}
	changed := false
	if len(p.spec.AddPodTemplateLabels) > 0 {
		ensureStringMapField(ensureMapField(tpl, "metadata"), "labels", p.spec.AddPodTemplateLabels)
		changed = true
	}
	if len(p.spec.AddPodTemplateAnnot) > 0 {
		ensureStringMapField(ensureMapField(tpl, "metadata"), "annotations", p.spec.AddPodTemplateAnnot)
		changed = true
	}
	return changed
}

func findPodTemplateMap(obj map[string]any) map[string]any {
	spec, ok := obj["spec"].(map[string]any)
	if !ok || spec == nil {
		return nil
	}
	if tpl, ok := spec["template"].(map[string]any); ok && tpl != nil {
		return tpl
	}
	if jt, ok := spec["jobTemplate"].(map[string]any); ok && jt != nil {
		if jspec, ok := jt["spec"].(map[string]any); ok && jspec != nil {
			if tpl, ok := jspec["template"].(map[string]any); ok && tpl != nil {
				return tpl
			}
		}
	}
	return nil
}

func (p *declarativePostRenderer) rewriteImages(obj map[string]any) bool {
	changed := false
	rewritePodSpec := func(podSpec map[string]any) {
		if podSpec == nil {
			return
		}
		for _, field := range []string{"containers", "initContainers", "ephemeralContainers"} {
			items, ok := podSpec[field].([]any)
			if !ok {
				continue
			}
			for _, item := range items {
				c, ok := item.(map[string]any)
				if !ok {
					continue
				}
				img, ok := c["image"].(string)
				if !ok || strings.TrimSpace(img) == "" {
					continue
				}
				rewritten := p.rewriteImageRef(img)
				if rewritten != img {
					c["image"] = rewritten
					changed = true
				}
			}
		}
	}
	if fmt.Sprint(obj["kind"]) == "Pod" {
		if spec, ok := obj["spec"].(map[string]any); ok {
			rewritePodSpec(spec)
		}
		return changed
	}
	if tpl := findPodTemplateMap(obj); tpl != nil {
		if podSpec, ok := tpl["spec"].(map[string]any); ok {
			rewritePodSpec(podSpec)
		}
	}
	return changed
}

func (p *declarativePostRenderer) rewriteImageRef(img string) string {
	out := img
	for _, rule := range p.spec.ImageRewrites {
		if strings.HasPrefix(out, rule.FromPrefix) {
			return rule.ToPrefix + strings.TrimPrefix(out, rule.FromPrefix)
		}
	}
	if p.spec.ImageRegistryPrefix != "" {
		prefix := strings.TrimRight(p.spec.ImageRegistryPrefix, "/")
		if !strings.HasPrefix(out, prefix+"/") {
			out = prefix + "/" + strings.TrimLeft(out, "/")
		}
	}
	return out
}

// applyPostRendererToRenderedFiles runs a declarative post-renderer over rendered
// template files in offline/cluster template mode while honoring PostRenderStrategy.
func applyPostRendererToRenderedFiles(rendered map[string]string, pr *declarativePostRenderer, strat action.PostRenderStrategy) (map[string]string, error) {
	if pr == nil {
		return rendered, nil
	}
	out := make(map[string]string, len(rendered))
	for _, fname := range slices.Sorted(maps.Keys(rendered)) {
		content := rendered[fname]
		if strings.HasSuffix(fname, "/NOTES.txt") || path.Base(fname) == "NOTES.txt" || strings.TrimSpace(content) == "" {
			out[fname] = content
			continue
		}
		modified, err := pr.runDocuments(bytes.NewBufferString(content), strat == action.PostRenderStrategyNoHooks)
		if err != nil {
			return nil, err
		}
		out[fname] = modified.String()
	}
	return out, nil
}
