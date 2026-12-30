// SPDX-License-Identifier: Apache-2.0

// Package sdk implements the native Helm Go SDK bridge protocol for Helm SDK Java.
package sdk

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"runtime/debug"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	kjson "sigs.k8s.io/json"
)

const (
	MaxRequest      = 16 << 20
	maxResponse     = 16 << 20
	maxArchiveBytes = 8 << 20
	maxTarBytes     = 32 << 20
	maxChartBytes   = 32 << 20
	maxFileBytes    = 8 << 20
	maxChartEntries = 4096
	maxChartDepth   = 32
	maxValuesBytes  = 2 << 20
	maxManifestSize = 8 << 20

	InvalidRequest  = `{"ok":false,"error":{"code":"INVALID_REQUEST","message":"Invalid request JSON."}}`
	RequestTooLarge = `{"ok":false,"error":{"code":"INPUT_LIMIT","message":"Request exceeds 16 MiB limit."}}`
	InternalError   = `{"ok":false,"error":{"code":"INTERNAL_ERROR","message":"Internal Helm SDK error."}}`
)

const (
	maxPendingCancels = 1024
	pendingCancelTTL  = 30 * time.Second
)

var (
	callMu         sync.Mutex
	activeCalls    = map[uint64]context.CancelFunc{}
	pendingCancels = map[uint64]time.Time{}
)

func prunePendingCancelsLocked(now time.Time) {
	for id, ts := range pendingCancels {
		if now.Sub(ts) > pendingCancelTTL {
			delete(pendingCancels, id)
		}
	}
	for len(pendingCancels) >= maxPendingCancels {
		var oldestID uint64
		var oldestTS time.Time
		first := true
		for id, ts := range pendingCancels {
			if first || ts.Before(oldestTS) {
				oldestID = id
				oldestTS = ts
				first = false
			}
		}
		if first {
			break
		}
		delete(pendingCancels, oldestID)
	}
}

// Cancel cooperates with an in-flight Dispatch call identified by callID.
// If Cancel arrives before Dispatch registers callID, the cancellation is recorded
// briefly so Dispatch cancels immediately upon registration (closing the race window)
// while still returning false because no active call was found yet.
func Cancel(callID uint64) bool {
	if callID == 0 {
		return false
	}
	callMu.Lock()
	cancel, ok := activeCalls[callID]
	if !ok {
		now := time.Now()
		prunePendingCancelsLocked(now)
		pendingCancels[callID] = now
		callMu.Unlock()
		return false
	}
	callMu.Unlock()
	cancel()
	return true
}

type wireEnvelope struct {
	Operation string          `json:"operation"`
	CallID    uint64          `json:"callId,omitempty"`
	Request   json.RawMessage `json:"request,omitempty"`
}

type apiError struct {
	Code            string            `json:"code"`
	Message         string            `json:"message"`
	MutationOutcome string            `json:"mutationOutcome,omitempty"`
	HTTPStatus      int               `json:"httpStatus,omitempty"`
	K8sReason       string            `json:"k8sReason,omitempty"`
	Details         map[string]string `json:"details,omitempty"`
}

type envelope struct {
	OK     bool      `json:"ok"`
	Result any       `json:"result,omitempty"`
	Error  *apiError `json:"error,omitempty"`
}

func okEnvelope(result any) envelope {
	return envelope{OK: true, Result: result}
}

func fail(code, message string) envelope {
	return envelope{Error: &apiError{Code: code, Message: message}}
}

func failDetails(code, message string, details map[string]string) envelope {
	return envelope{Error: &apiError{Code: code, Message: message, Details: details}}
}

func failMutation(code, message string, attempted bool, httpStatus int, k8sReason string, details map[string]string) envelope {
	outcome := "NOT_ATTEMPTED"
	if attempted {
		outcome = "INDETERMINATE"
	}
	return envelope{Error: &apiError{
		Code:            code,
		Message:         message,
		MutationOutcome: outcome,
		HTTPStatus:      httpStatus,
		K8sReason:       k8sReason,
		Details:         details,
	}}
}

func sha256Hex(data []byte) string {
	sum := sha256.Sum256(data)
	return hex.EncodeToString(sum[:])
}

func helmVersion() string {
	if info, ok := debug.ReadBuildInfo(); ok {
		for _, dep := range info.Deps {
			if dep.Path == "helm.sh/helm/v4" {
				if dep.Replace != nil {
					return dep.Replace.Version
				}
				return dep.Version
			}
		}
	}
	return ""
}

// validJSONText rejects invalid UTF-8, unpaired UTF-16 surrogates in \uXXXX escapes,
// and embedded NUL bytes (\u0000 or raw 0x00) uniformly across all operations.
func validJSONText(data []byte) bool {
	if !utf8.Valid(data) {
		return false
	}
	if bytes.IndexByte(data, 0) >= 0 {
		return false
	}
	inString := false
	for i := 0; i < len(data); i++ {
		c := data[i]
		if !inString {
			if c == '"' {
				inString = true
			}
			continue
		}
		if c == '"' {
			inString = false
			continue
		}
		if c != '\\' {
			continue
		}
		if i+1 >= len(data) {
			return false
		}
		i++
		if data[i] != 'u' {
			continue
		}
		if i+4 >= len(data) {
			return false
		}
		v, err := strconv.ParseUint(string(data[i+1:i+5]), 16, 16)
		if err != nil || v == 0 {
			return false
		}
		i += 4
		if v >= 0xd800 && v <= 0xdbff {
			if i+6 >= len(data) || data[i+1] != '\\' || data[i+2] != 'u' {
				return false
			}
			low, err := strconv.ParseUint(string(data[i+3:i+7]), 16, 16)
			if err != nil || low < 0xdc00 || low > 0xdfff {
				return false
			}
			i += 6
		} else if v >= 0xdc00 && v <= 0xdfff {
			return false
		}
	}
	return !inString
}

// strictDecode decodes a single JSON object into dst, rejecting unknown fields,
// duplicate object keys, case-folded field aliases, and trailing tokens.
func strictDecode(data []byte, dst any) error {
	if len(data) == 0 {
		return errors.New("empty json")
	}
	if !hasExactSingleJSONValue(data) {
		return errors.New("trailing json tokens")
	}
	strictErrs, err := kjson.UnmarshalStrict(data, dst, kjson.DisallowUnknownFields, kjson.DisallowDuplicateFields)
	if err != nil || len(strictErrs) > 0 {
		return errors.New("strict json validation failed")
	}
	return nil
}

func hasExactSingleJSONValue(data []byte) bool {
	dec := json.NewDecoder(bytes.NewReader(data))
	var raw json.RawMessage
	if err := dec.Decode(&raw); err != nil {
		return false
	}
	var extra any
	return errors.Is(dec.Decode(&extra), io.EOF)
}

var supportedOperations = []string{
	"version",
	"capabilities",
	"show",
	"template",
	"package",
	"lint",
	"coalesceValues",
	"validateValues",
	"createChart",
	"clusterCapabilities",
	"listReleases",
	"history",
	"getRelease",
	"getReleaseMetadata",
	"getReleaseValues",
	"getReleaseContent",
	"getReleaseStatus",
	"getReleaseReadiness",
	"diffReleaseRevisions",
	"install",
	"upgrade",
	"rollback",
	"uninstall",
	"testRelease",
	"previewInstall",
	"previewUpgrade",
	"previewRollback",
	"previewUninstall",
	"previewServerSideUpgrade",
	"upgradeServerSide",
	"searchRepositoryCharts",
	"resolveRepositoryChart",
	"pullRepositoryChart",
	"generateRepositoryIndex",
	"listOciTags",
	"resolveOciChart",
	"pullOciChart",
	"pushOciChart",
	"pullOciArtifact",
	"pushOciArtifact",
	"listOciReferrers",
	"listDependencies",
	"buildLockedDependencies",
	"updateDependencies",
	"verifyProvenance",
	"signChart",
}

type capabilitiesResult struct {
	ABIVersion      int      `json:"abiVersion"`
	HelmVersion     string   `json:"helmVersion"`
	Operations      []string `json:"operations"`
	Features        []string `json:"features"`
	StorageDrivers  []string `json:"storageDrivers"`
	WaitStrategies  []string `json:"waitStrategies"`
	GuardrailScopes []string `json:"guardrailScopes"`
}

// Dispatch executes one UTF-8 JSON request in a single pass with cooperative cancellation.
func Dispatch(data []byte) (out []byte) {
	defer func() {
		if recover() != nil {
			out = []byte(InternalError)
		}
	}()
	if len(data) > MaxRequest {
		return []byte(RequestTooLarge)
	}
	if !validJSONText(data) {
		return []byte(InvalidRequest)
	}
	var env wireEnvelope
	if err := strictDecode(data, &env); err != nil || env.Operation == "" {
		return []byte(InvalidRequest)
	}
	ctx, cancel := context.WithCancel(context.Background())
	if env.CallID != 0 {
		callMu.Lock()
		if _, exists := activeCalls[env.CallID]; exists {
			callMu.Unlock()
			cancel()
			return encodeEnvelope(fail("INVALID_REQUEST", "Duplicate active callId."))
		}
		activeCalls[env.CallID] = cancel
		var preCancelled bool
		if ts, ok := pendingCancels[env.CallID]; ok {
			delete(pendingCancels, env.CallID)
			preCancelled = time.Since(ts) <= pendingCancelTTL
		}
		callMu.Unlock()
		if preCancelled {
			cancel()
		}
		defer func() {
			callMu.Lock()
			delete(activeCalls, env.CallID)
			delete(pendingCancels, env.CallID)
			callMu.Unlock()
		}()
	}
	defer cancel()

	var resp envelope
	switch env.Operation {
	case "version":
		if len(env.Request) != 0 && string(bytes.TrimSpace(env.Request)) != "{}" {
			resp = fail("INVALID_REQUEST", "version does not accept request parameters.")
		} else if v := helmVersion(); v != "" {
			resp = okEnvelope(map[string]string{"helmVersion": v})
		} else {
			resp = fail("INTERNAL_ERROR", "Linked Helm version is unavailable.")
		}
	case "capabilities":
		if len(env.Request) != 0 && string(bytes.TrimSpace(env.Request)) != "{}" {
			resp = fail("INVALID_REQUEST", "capabilities does not accept request parameters.")
		} else {
			resp = okEnvelope(capabilitiesResult{
				ABIVersion:  1,
				HelmVersion: helmVersion(),
				Operations:  supportedOperations,
				Features: []string{
					"IN_MEMORY_CHART_ARCHIVES",
					"LAYERED_VALUES_AND_STRVALS",
					"COOPERATIVE_CANCELLATION",
					"KUBECONFIG_AND_MTLS",
					"KUBERNETES_IMPERSONATION",
					"GENERAL_HELM_LIFECYCLE",
					"OPTIONAL_GUARDRAIL_POLICY",
					"DECLARATIVE_POST_RENDERER",
					"KSTATUS_FULL_READINESS",
					"CLUSTER_LOOKUP_TEMPLATE",
					"SERVER_DRY_RUN",
					"REPOSITORY_INDEX_GENERATION",
					"OCI_REDIRECTS_AND_PROVENANCE",
					"OCI_CHART_ANNOTATIONS",
					"OCI_REFERRERS",
					"GENERIC_OCI_ARTIFACTS",
					"REPOSITORY_AND_OCI_MTLS",
					"GUARDRAIL_FORBIDDEN_METADATA",
					"DRY_RUN_HIDE_SECRET",
					"OFFLINE_OCI_DEPENDENCIES",
					"CONTROLLED_ONLINE_DEPENDENCIES",
					"CHART_SCAFFOLD_CREATE",
					"SQL_STORAGE_DRIVER",
					"OPENPGP_SIGNING_SUBKEYS",
					"OPENPGP_MULTI_BLOCK_AND_KEYBOX",
					"STRUCTURED_SAFE_DIAGNOSTICS",
				},
				StorageDrivers:  []string{"SECRET", "CONFIGMAP", "SQL"},
				WaitStrategies:  []string{"HOOK_ONLY", "LEGACY", "WATCHER"},
				GuardrailScopes: []string{"NAMED_CONFIG_MAPS", "NAMED_APPLICATION_RESOURCES", "CUSTOM"},
			})
		}
	case "show":
		resp = handleShow(ctx, env.Request)
	case "template":
		resp = handleTemplate(ctx, env.Request)
	case "package":
		resp = handlePackage(ctx, env.Request)
	case "lint":
		resp = handleLint(ctx, env.Request)
	case "coalesceValues":
		resp = handleCoalesceValues(ctx, env.Request)
	case "validateValues":
		resp = handleValidateValues(ctx, env.Request)
	case "createChart":
		resp = handleCreateChart(ctx, env.Request)
	case "clusterCapabilities":
		resp = handleClusterCapabilities(ctx, env.Request)
	case "listReleases":
		resp = handleListReleases(ctx, env.Request)
	case "history":
		resp = handleHistory(ctx, env.Request)
	case "getRelease":
		resp = handleGetRelease(ctx, env.Request)
	case "getReleaseMetadata":
		resp = handleGetReleaseMetadata(ctx, env.Request)
	case "getReleaseValues":
		resp = handleGetReleaseValues(ctx, env.Request)
	case "getReleaseContent":
		resp = handleGetReleaseContent(ctx, env.Request)
	case "getReleaseStatus":
		resp = handleGetReleaseStatus(ctx, env.Request)
	case "getReleaseReadiness":
		resp = handleGetReleaseReadiness(ctx, env.Request)
	case "diffReleaseRevisions":
		resp = handleDiffReleaseRevisions(ctx, env.Request)
	case "install":
		resp = handleInstall(ctx, env.Request)
	case "upgrade":
		resp = handleUpgrade(ctx, env.Request)
	case "rollback":
		resp = handleRollback(ctx, env.Request)
	case "uninstall":
		resp = handleUninstall(ctx, env.Request)
	case "testRelease":
		resp = handleTestRelease(ctx, env.Request)
	case "previewInstall":
		resp = handlePreviewInstall(ctx, env.Request)
	case "previewUpgrade":
		resp = handlePreviewUpgrade(ctx, env.Request)
	case "previewRollback":
		resp = handlePreviewRollback(ctx, env.Request)
	case "previewUninstall":
		resp = handlePreviewUninstall(ctx, env.Request)
	case "previewServerSideUpgrade":
		resp = handlePreviewServerSideUpgrade(ctx, env.Request)
	case "upgradeServerSide":
		resp = handleUpgradeServerSide(ctx, env.Request)
	case "searchRepositoryCharts":
		resp = handleSearchRepository(ctx, env.Request)
	case "resolveRepositoryChart":
		resp = handleResolveRepository(ctx, env.Request)
	case "pullRepositoryChart":
		resp = handlePullRepository(ctx, env.Request)
	case "generateRepositoryIndex":
		resp = handleGenerateRepositoryIndex(ctx, env.Request)
	case "listOciTags":
		resp = handleListOCITags(ctx, env.Request)
	case "resolveOciChart":
		resp = handleResolveOCI(ctx, env.Request)
	case "pullOciChart":
		resp = handlePullOCI(ctx, env.Request)
	case "pushOciChart":
		resp = handlePushOCI(ctx, env.Request)
	case "pullOciArtifact":
		resp = handlePullOCIArtifact(ctx, env.Request)
	case "pushOciArtifact":
		resp = handlePushOCIArtifact(ctx, env.Request)
	case "listOciReferrers":
		resp = handleListOCIReferrers(ctx, env.Request)
	case "listDependencies":
		resp = handleListDependencies(ctx, env.Request)
	case "buildLockedDependencies":
		resp = handleBuildDependencies(ctx, env.Request)
	case "updateDependencies":
		resp = handleUpdateDependencies(ctx, env.Request)
	case "verifyProvenance":
		resp = handleVerifyProvenance(ctx, env.Request)
	case "signChart":
		resp = handleSignChart(ctx, env.Request)
	default:
		resp = fail("UNSUPPORTED_OPERATION", "Unsupported operation: "+env.Operation)
	}
	return encodeEnvelope(resp)
}

func encodeEnvelope(e envelope) []byte {
	out, err := json.Marshal(e)
	if err != nil {
		return []byte(InternalError)
	}
	if len(out) > maxResponse {
		out, _ = json.Marshal(fail("OUTPUT_LIMIT", "Encoded response exceeds 16 MiB limit."))
	}
	return out
}

func sanitizeForDiagnostic(raw string, scratchDir string, maxLen int) string {
	s := raw
	if scratchDir != "" {
		s = strings.ReplaceAll(s, scratchDir, "<chart>")
		s = strings.ReplaceAll(s, strings.ReplaceAll(scratchDir, "\\", "/"), "<chart>")
	}
	s = strings.TrimSpace(s)
	if len(s) > maxLen {
		s = s[:maxLen] + "..."
	}
	return s
}
