// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"time"

	"github.com/Masterminds/semver/v3"
	v2 "helm.sh/helm/v4/pkg/chart/v2"
	"helm.sh/helm/v4/pkg/chart/v2/loader"
	v2util "helm.sh/helm/v4/pkg/chart/v2/util"
	"helm.sh/helm/v4/pkg/downloader"
	"helm.sh/helm/v4/pkg/getter"
	repo "helm.sh/helm/v4/pkg/repo/v1"
	"sigs.k8s.io/yaml"
)

const defaultDepTimeout = 60 * time.Second

// --- listDependencies ---

type listDepsRequest struct {
	Source chartInput `json:"source"`
}

type dependencyStatusDTO struct {
	Name       string `json:"name"`
	Version    string `json:"version"`
	Repository string `json:"repository,omitempty"`
	Alias      string `json:"alias,omitempty"`
	Condition  string `json:"condition,omitempty"`
	Vendored   bool   `json:"vendored"`
	Status     string `json:"status"` // OK | MISSING | WRONG_VERSION
}

type listDepsResult struct {
	ChartName    string                `json:"chartName"`
	ChartVersion string                `json:"chartVersion"`
	HasLock      bool                  `json:"hasLock"`
	Dependencies []dependencyStatusDTO `json:"dependencies"`
}

func handleListDependencies(ctx context.Context, raw json.RawMessage) envelope {
	var req listDepsRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid listDependencies request.")
	}
	captured, err := loadHelmChart(ctx, req.Source)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	ch := captured.Chart
	vendored := map[string][]*v2.Chart{}
	for _, dep := range ch.Dependencies() {
		if dep == nil {
			continue
		}
		vendored[dep.Name()] = append(vendored[dep.Name()], dep)
	}
	out := make([]dependencyStatusDTO, 0, len(ch.Metadata.Dependencies))
	for _, d := range ch.Metadata.Dependencies {
		item := dependencyStatusDTO{
			Name:       d.Name,
			Version:    d.Version,
			Repository: d.Repository,
			Alias:      d.Alias,
			Condition:  d.Condition,
			Status:     "MISSING",
		}
		lookupKey := d.Name
		if d.Alias != "" {
			if _, ok := vendored[d.Alias]; ok {
				lookupKey = d.Alias
			}
		}
		if subs := vendored[lookupKey]; len(subs) > 0 {
			var chosen *v2.Chart
			c, cErr := semver.NewConstraint(d.Version)
			for _, candidate := range subs {
				if candidate == nil || candidate.Metadata == nil {
					continue
				}
				if chosen == nil {
					chosen = candidate
				}
				if cErr == nil {
					if sv, err := semver.NewVersion(candidate.Metadata.Version); err == nil && c.Check(sv) {
						chosen = candidate
						break
					}
				}
			}
			if chosen != nil && chosen.Metadata != nil {
				item.Vendored = true
				if cErr == nil {
					if sv, err := semver.NewVersion(chosen.Metadata.Version); err == nil && c.Check(sv) {
						item.Status = "OK"
					} else {
						item.Status = "WRONG_VERSION"
					}
				} else {
					item.Status = "OK"
				}
			}
		}
		out = append(out, item)
	}
	return okEnvelope(listDepsResult{
		ChartName:    ch.Name(),
		ChartVersion: ch.Metadata.Version,
		HasLock:      ch.Lock != nil,
		Dependencies: out,
	})
}

// --- buildLockedDependencies & updateDependencies (offline with oci:// & in-memory support!) ---

type depArtifactInput struct {
	Chart      chartInput `json:"chart"`
	Repository string     `json:"repository,omitempty"`
}

type depRepoConnectionInput struct {
	DeclaredURL string                    `json:"declaredUrl"`
	Connection  repositoryConnectionInput `json:"connection"`
}

type depOciConnectionInput struct {
	DeclaredURL string             `json:"declaredUrl"`
	Connection  ociConnectionInput `json:"connection"`
}

type depRequest struct {
	Source                 chartInput               `json:"source"`
	Artifacts              []depArtifactInput       `json:"artifacts,omitempty"`
	Repositories           []depRepoConnectionInput `json:"repositories,omitempty"`
	OciRegistries          []depOciConnectionInput  `json:"ociRegistries,omitempty"`
	ExpectedLockSHA256     string                   `json:"expectedLockSha256,omitempty"`
	SourceDateEpochSeconds *int64                   `json:"sourceDateEpochSeconds,omitempty"`
	StrictPins             bool                     `json:"strictPins,omitempty"`
	TimeoutMillis          int                      `json:"timeoutMillis,omitempty"`
}

type depEvidenceDTO struct {
	Name       string `json:"name"`
	Version    string `json:"version"`
	Repository string `json:"repository,omitempty"`
	SHA256     string `json:"sha256"`
}

type depResult struct {
	Archive    packageResult    `json:"archive"`
	LockYAML   string           `json:"lockYaml,omitempty"`
	LockSHA256 string           `json:"lockSha256,omitempty"`
	Sources    []depEvidenceDTO `json:"sources"`
}

type memoryDepGetter struct {
	files map[string][]byte
}

func (g *memoryDepGetter) Get(href string, _ ...getter.Option) (*bytes.Buffer, error) {
	data, ok := g.files[href]
	if !ok {
		return nil, fmt.Errorf("offline dependency artifact not found for %s", href)
	}
	return bytes.NewBuffer(bytes.Clone(data)), nil
}

func dependencyPullErrorEnvelope(err error, depName string) envelope {
	var dpe *depPullError
	if errors.As(err, &dpe) && dpe.apiErr != nil {
		cp := *dpe.apiErr
		details := cloneStringMap(cp.Details)
		if details == nil {
			details = map[string]string{}
		}
		details["dependency"] = depName
		cp.Details = details
		return envelope{Error: &cp}
	}
	return failDetails("DEPENDENCY_VERSION_MISMATCH", "Controlled online dependency pull failed: "+sanitizeForDiagnostic(err.Error(), "", 256), map[string]string{"dependency": depName})
}

func canonicalDepRepoURL(raw string) string {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" || strings.HasPrefix(trimmed, "file://") {
		return trimmed
	}
	u, err := url.Parse(trimmed)
	if err != nil {
		return trimmed
	}
	u.Scheme = strings.ToLower(u.Scheme)
	u.Host = strings.ToLower(u.Host)
	u.Path = strings.TrimRight(u.Path, "/")
	return u.String()
}

func handleBuildDependencies(ctx context.Context, raw json.RawMessage) envelope {
	return runOfflineDependencies(ctx, raw, false)
}

func handleUpdateDependencies(ctx context.Context, raw json.RawMessage) envelope {
	return runOfflineDependencies(ctx, raw, true)
}

func runOfflineDependencies(parentCtx context.Context, raw json.RawMessage, isUpdate bool) (resp envelope) {
	var req depRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid dependency request.")
	}
	if req.SourceDateEpochSeconds != nil && (*req.SourceDateEpochSeconds < 0 || *req.SourceDateEpochSeconds > maxSourceDateEpoch) {
		return fail("INVALID_REQUEST", "sourceDateEpochSeconds out of valid UTC range.")
	}
	if req.TimeoutMillis < 0 || req.TimeoutMillis > maxClusterTimeoutMs {
		return failDetails("INVALID_REQUEST", "timeoutMillis must be 0..300000 ms.", map[string]string{"field": "timeoutMillis"})
	}
	timeout := defaultDepTimeout
	if req.TimeoutMillis > 0 {
		timeout = time.Duration(req.TimeoutMillis) * time.Millisecond
	}
	ctx, cancel := context.WithTimeout(parentCtx, timeout)
	defer cancel()

	parent, err := loadHelmChart(ctx, req.Source)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	parentChart := parent.Chart

	// Strip stale charts/ so dependencies are cleanly assembled from approved inputs.
	cleanFiles := make([]capturedFile, 0, len(parent.Files))
	var rawLock []byte
	for _, f := range parent.Files {
		if strings.HasPrefix(f.Name, "charts/") {
			continue
		}
		if f.Name == "Chart.lock" {
			rawLock = f.Data
		}
		cleanFiles = append(cleanFiles, f)
	}
	parent.Files = cleanFiles
	if req.ExpectedLockSHA256 != "" {
		if len(rawLock) == 0 || sha256Hex(rawLock) != req.ExpectedLockSHA256 {
			return fail("DIGEST_MISMATCH", "Parent Chart.lock SHA-256 did not match expectedLockSha256.")
		}
	}

	// Handle zero-dependency charts gracefully as a clean packaging pass.
	if len(parentChart.Metadata.Dependencies) == 0 {
		if !isUpdate && len(rawLock) == 0 {
			// Nothing to resolve; package directly.
		}
		return packageAssembledChart(ctx, parent, nil, req.SourceDateEpochSeconds)
	}
	if !isUpdate && len(rawLock) == 0 {
		return fail("DEPENDENCY_LOCK_MISSING", "buildLockedDependencies requires an existing Chart.lock.")
	}

	// Load all caller-supplied dependency artifacts (supports ARCHIVE_PATH, ARCHIVE_BYTES,
	// AND DIRECTORY for file:// local subchart dependencies!).
	type loadedArtifact struct {
		name       string
		version    string
		repoURL    string
		sha256     string
		archiveRaw []byte
		captured   *capturedChart
		meta       *v2.Metadata
	}
	var artifacts []loadedArtifact
	for _, a := range req.Artifacts {
		capDep, err := loadHelmChart(ctx, a.Chart)
		if err != nil {
			return chartErrorEnvelope(err)
		}
		if len(capDep.ArchiveRaw) == 0 && !strings.HasPrefix(strings.TrimSpace(a.Repository), "file://") {
			return fail("INVALID_REQUEST", "Remote dependency artifacts must be .tgz archives (ARCHIVE_PATH or ARCHIVE_BYTES); DIRECTORY sources require a file:// repository.")
		}
		digestHex := capDep.ArchiveSHA
		if digestHex == "" {
			// Compute deterministic digest over captured local directory files for provenance evidence.
			var sumBuf bytes.Buffer
			for _, f := range capDep.Files {
				sumBuf.WriteString(f.Name)
				sumBuf.WriteByte(0)
				sumBuf.Write(f.Data)
				sumBuf.WriteByte(0)
			}
			digestHex = sha256Hex(sumBuf.Bytes())
		}
		artifacts = append(artifacts, loadedArtifact{
			name:       capDep.Chart.Name(),
			version:    capDep.Chart.Metadata.Version,
			repoURL:    canonicalDepRepoURL(a.Repository),
			sha256:     digestHex,
			archiveRaw: capDep.ArchiveRaw,
			captured:   capDep,
			meta:       capDep.Chart.Metadata,
		})
	}

	// Build explicit, zero-ambient online repository & OCI connection lookup tables.
	onlineRepos := map[string]repositoryConnectionInput{}
	for _, r := range req.Repositories {
		key := canonicalDepRepoURL(r.DeclaredURL)
		if key == "" {
			key = canonicalDepRepoURL(r.Connection.BaseURL)
		}
		if key == "" {
			return fail("INVALID_REQUEST", "Each dependency repository entry requires declaredUrl or baseUrl.")
		}
		if _, dup := onlineRepos[key]; dup {
			return failDetails("INVALID_REQUEST", "Duplicate dependency repository connection declaration.", map[string]string{"declaredUrl": key})
		}
		onlineRepos[key] = r.Connection
	}
	onlineOci := map[string]ociConnectionInput{}
	for _, o := range req.OciRegistries {
		key := canonicalDepRepoURL(o.DeclaredURL)
		if key == "" {
			return fail("INVALID_REQUEST", "Each dependency OCI registry entry requires declaredUrl.")
		}
		if _, dup := onlineOci[key]; dup {
			return failDetails("INVALID_REQUEST", "Duplicate dependency OCI registry connection declaration.", map[string]string{"declaredUrl": key})
		}
		onlineOci[key] = o.Connection
	}

	// Determine target version per dependency (pinned lock version on build, Chart.yaml constraint on update).
	lockVersionByKey := map[string]string{}
	if !isUpdate && parentChart.Lock != nil {
		for _, ld := range parentChart.Lock.Dependencies {
			lockVersionByKey[ld.Name+"\x00"+canonicalDepRepoURL(ld.Repository)] = ld.Version
		}
	}

	// Pull any unsatisfied remote dependencies through caller-approved explicit connections.
	for _, d := range parentChart.Metadata.Dependencies {
		if d.Repository == "" || strings.HasPrefix(d.Repository, "file://") {
			continue
		}
		canonRepo := canonicalDepRepoURL(d.Repository)
		hasOffline := false
		for _, art := range artifacts {
			if art.name == d.Name && (art.repoURL == "" || art.repoURL == canonRepo) {
				hasOffline = true
				break
			}
		}
		if hasOffline {
			continue
		}
		verSpec := d.Version
		if locked, ok := lockVersionByKey[d.Name+"\x00"+canonRepo]; ok && locked != "" {
			verSpec = locked
		}
		if repoConn, ok := onlineRepos[canonRepo]; ok {
			rawTgz, ch, digestHex, perr := pullChartArchiveFromRepo(ctx, repoConn, d.Name, verSpec)
			if perr != nil {
				return dependencyPullErrorEnvelope(perr, d.Name)
			}
			artifacts = append(artifacts, loadedArtifact{
				name:       ch.Name(),
				version:    ch.Metadata.Version,
				repoURL:    canonRepo,
				sha256:     digestHex,
				archiveRaw: rawTgz,
				meta:       ch.Metadata,
			})
		} else if ociConn, ok := onlineOci[canonRepo]; ok {
			// If declared oci:// URL points at a chart prefix (e.g. oci://registry/charts),
			// append /<depName> when ociConn.Repository doesn't already end with /<depName>.
			effectiveConn := ociConn
			trimmedRepo := strings.Trim(strings.TrimSpace(effectiveConn.Repository), "/")
			if trimmedRepo != d.Name && !strings.HasSuffix(trimmedRepo, "/"+d.Name) {
				effectiveConn.Repository = trimmedRepo + "/" + d.Name
			}
			rawTgz, ch, digestHex, perr := pullChartArchiveFromOCI(ctx, effectiveConn, d.Name, verSpec)
			if perr != nil {
				return dependencyPullErrorEnvelope(perr, d.Name)
			}
			artifacts = append(artifacts, loadedArtifact{
				name:       ch.Name(),
				version:    ch.Metadata.Version,
				repoURL:    canonRepo,
				sha256:     digestHex,
				archiveRaw: rawTgz,
				meta:       ch.Metadata,
			})
		}
	}

	scratch, err := newScratchDirectory()
	if err != nil {
		return fail("INTERNAL_ERROR", "Could not allocate private scratch directory.")
	}
	defer func() {
		if rerr := os.RemoveAll(scratch); rerr != nil {
			resp = fail("INTERNAL_ERROR", "Private scratch directory cleanup failed.")
		}
	}()

	chartDir := filepath.Join(scratch, "work", "chart")
	if err := os.MkdirAll(chartDir, 0700); err != nil {
		return fail("INTERNAL_ERROR", "Could not prepare scratch chart directory.")
	}

	// Map remote repositories (BOTH http(s):// AND oci://) to isolated offline synthetic HTTPS
	// memory-getter aliases AND map file:// local subcharts strictly inside private scratch!
	repoAliases := map[string]string{}     // canonical original repoURL -> synthetic repoURL
	aliasToOriginal := map[string]string{} // synthetic repoURL -> original repoURL
	memFiles := map[string][]byte{}
	repoFile := repo.NewFile()
	repoCacheDir := filepath.Join(scratch, "repo-cache")
	contentCacheDir := filepath.Join(scratch, "content-cache")
	if err := os.MkdirAll(repoCacheDir, 0700); err != nil {
		return fail("INTERNAL_ERROR", "Could not create scratch repo cache.")
	}
	if err := os.MkdirAll(contentCacheDir, 0700); err != nil {
		return fail("INTERNAL_ERROR", "Could not create scratch content cache.")
	}

	usedArtifact := make([]bool, len(artifacts))
	idxByAlias := map[string]*repo.IndexFile{}
	ensureAlias := func(origRepo string) (aliasName string, synthURL string) {
		canon := canonicalDepRepoURL(origRepo)
		if existing, ok := repoAliases[canon]; ok {
			for _, e := range repoFile.Repositories {
				if e.URL == existing {
					return e.Name, existing
				}
			}
		}
		aliasName = fmt.Sprintf("offline-%d", len(repoAliases)+1)
		synthURL = fmt.Sprintf("https://127.0.0.1:1/helm-sdk-dep/%s", aliasName)
		repoAliases[canon] = synthURL
		aliasToOriginal[synthURL] = origRepo
		repoFile.Update(&repo.Entry{Name: aliasName, URL: synthURL})
		idxByAlias[aliasName] = repo.NewIndexFile()
		return aliasName, synthURL
	}

	// Rewrite Chart.yaml (and Chart.lock for build) inside scratch so oci://, http(s)://,
	// and file:// repos resolve strictly inside our private scratch!
	rewrittenMeta := *parentChart.Metadata
	rewrittenDeps := make([]*v2.Dependency, len(parentChart.Metadata.Dependencies))
	localDepSeq := 0
	for i, d := range parentChart.Metadata.Dependencies {
		cp := *d
		if strings.HasPrefix(cp.Repository, "file://") {
			matchedIdx := -1
			for j, art := range artifacts {
				if art.name != cp.Name {
					continue
				}
				if art.repoURL != "" && art.repoURL != canonicalDepRepoURL(d.Repository) {
					continue
				}
				matchedIdx = j
				break
			}
			if matchedIdx < 0 {
				return failDetails("DEPENDENCY_VERSION_MISMATCH", "No approved local chart artifact provided for file:// dependency.", map[string]string{"dependency": cp.Name})
			}
			localDepSeq++
			relDir := fmt.Sprintf("../local-dep-%d", localDepSeq)
			localStage := filepath.Join(scratch, "work", fmt.Sprintf("local-dep-%d", localDepSeq))
			if err := os.MkdirAll(localStage, 0700); err != nil {
				return fail("INTERNAL_ERROR", "Could not create scratch local dependency directory.")
			}
			if err := materializeChart(artifacts[matchedIdx].captured, localStage); err != nil {
				return fail("INTERNAL_ERROR", "Could not materialize local file:// dependency chart.")
			}
			synthFileURL := "file://" + relDir
			repoAliases[canonicalDepRepoURL(d.Repository)] = synthFileURL
			aliasToOriginal[synthFileURL] = d.Repository
			cp.Repository = synthFileURL
			usedArtifact[matchedIdx] = true
		} else if cp.Repository != "" {
			aliasName, synthURL := ensureAlias(cp.Repository)
			cp.Repository = synthURL
			matchedAny := false
			for j, art := range artifacts {
				if art.name != cp.Name {
					continue
				}
				if art.repoURL != "" && art.repoURL != canonicalDepRepoURL(d.Repository) {
					continue
				}
				if len(art.archiveRaw) == 0 {
					continue
				}
				artURL := fmt.Sprintf("%s/%s-%s-%s.tgz", synthURL, art.name, art.version, art.sha256[:12])
				memFiles[artURL] = art.archiveRaw
				idx := idxByAlias[aliasName]
				if _, exists := idx.Entries[art.name]; !exists {
					idx.Entries[art.name] = repo.ChartVersions{}
				}
				alreadyInIdx := false
				for _, cv := range idx.Entries[art.name] {
					if cv.Version == art.version {
						alreadyInIdx = true
						break
					}
				}
				if !alreadyInIdx {
					idx.Entries[art.name] = append(idx.Entries[art.name], &repo.ChartVersion{
						Metadata: art.meta,
						URLs:     []string{artURL},
						Digest:   art.sha256,
						Created:  time.Unix(0, 0).UTC(),
					})
				}
				usedArtifact[j] = true
				matchedAny = true
			}
			if !matchedAny {
				return failDetails("DEPENDENCY_VERSION_MISMATCH", "No approved local artifact or explicit repository connection provided for chart dependency.", map[string]string{"dependency": cp.Name})
			}
		}
		rewrittenDeps[i] = &cp
	}
	rewrittenMeta.Dependencies = rewrittenDeps

	if req.StrictPins {
		// StrictPins enforces 1:1 artifact pin matching while permitting shared approved repository/OCI connection tables.
		for j, used := range usedArtifact {
			if !used {
				return failDetails("DEPENDENCY_PIN_CONFLICT", "Unused dependency artifact supplied under strictPins mode.", map[string]string{"artifact": artifacts[j].name})
			}
		}
	}

	// Write synthetic index.yaml files into scratch repoCacheDir & memory getter.
	for aliasName, idx := range idxByAlias {
		idx.SortEntries()
		idxBytes, err := yaml.Marshal(idx)
		if err != nil {
			return fail("INTERNAL_ERROR", "Could not serialize offline dependency index.")
		}
		indexPath := filepath.Join(repoCacheDir, aliasName+"-index.yaml")
		if err := os.WriteFile(indexPath, idxBytes, 0600); err != nil {
			return fail("INTERNAL_ERROR", "Could not write offline dependency index.")
		}
		for _, entry := range repoFile.Repositories {
			if entry.Name == aliasName {
				memFiles[entry.URL+"/index.yaml"] = idxBytes
			}
		}
	}
	repoConfigPath := filepath.Join(scratch, "repositories.yaml")
	if err := repoFile.WriteFile(repoConfigPath, 0600); err != nil {
		return fail("INTERNAL_ERROR", "Could not write offline repositories.yaml.")
	}

	// Materialize parent chart with rewritten Chart.yaml (and rewritten Chart.lock on Build).
	stagedParent := &capturedChart{Dirs: parent.Dirs, Files: make([]capturedFile, 0, len(parent.Files))}
	rewrittenMetaBytes, err := yaml.Marshal(&rewrittenMeta)
	if err != nil {
		return fail("INTERNAL_ERROR", "Could not serialize rewritten Chart.yaml.")
	}
	for _, f := range parent.Files {
		switch f.Name {
		case "Chart.yaml":
			stagedParent.Files = append(stagedParent.Files, capturedFile{Name: f.Name, Data: rewrittenMetaBytes, ModTime: f.ModTime})
		case "Chart.lock":
			if !isUpdate && parentChart.Lock != nil {
				lockCopy := *parentChart.Lock
				lockDeps := make([]*v2.Dependency, len(parentChart.Lock.Dependencies))
				for i, ld := range parentChart.Lock.Dependencies {
					cp := *ld
					if synth, ok := repoAliases[canonicalDepRepoURL(cp.Repository)]; ok {
						cp.Repository = synth
					}
					lockDeps[i] = &cp
				}
				lockCopy.Dependencies = lockDeps
				if digestStr, derr := hashLockReq(rewrittenMeta.Dependencies, lockCopy.Dependencies); derr == nil {
					lockCopy.Digest = digestStr
				}
				lb, err := yaml.Marshal(&lockCopy)
				if err != nil {
					return fail("DEPENDENCY_LOCK_INVALID", "Could not prepare rewritten Chart.lock.")
				}
				stagedParent.Files = append(stagedParent.Files, capturedFile{Name: f.Name, Data: lb, ModTime: f.ModTime})
			}
		default:
			stagedParent.Files = append(stagedParent.Files, f)
		}
	}
	if err := materializeChart(stagedParent, chartDir); err != nil {
		return fail("INTERNAL_ERROR", "Could not materialize chart into scratch.")
	}

	memGetter := &memoryDepGetter{files: memFiles}
	providers := getter.Providers{{
		Schemes: []string{"https"},
		New:     func(...getter.Option) (getter.Getter, error) { return memGetter, nil },
	}}
	mgr := &downloader.Manager{
		Out:              io.Discard,
		ChartPath:        chartDir,
		Verify:           downloader.VerifyNever,
		SkipUpdate:       true,
		Getters:          providers,
		RepositoryConfig: repoConfigPath,
		RepositoryCache:  repoCacheDir,
		ContentCache:     contentCacheDir,
	}

	if isUpdate {
		if err := mgr.Update(); err != nil {
			return fail("DEPENDENCY_VERSION_MISMATCH", "Helm dependency update failed: "+sanitizeForDiagnostic(err.Error(), scratch, 256))
		}
	} else {
		if err := mgr.Build(); err != nil {
			return fail("DEPENDENCY_LOCK_INVALID", "Helm locked dependency build failed: "+sanitizeForDiagnostic(err.Error(), scratch, 256))
		}
	}

	// Restore original Chart.yaml & canonicalize original repository URLs (including oci://) in Chart.lock!
	origChartYAML := findCapturedFile(parent.Files, "Chart.yaml")
	if err := os.WriteFile(filepath.Join(chartDir, "Chart.yaml"), origChartYAML, 0600); err != nil {
		return fail("INTERNAL_ERROR", "Could not restore original Chart.yaml.")
	}
	finalLockPath := filepath.Join(chartDir, "Chart.lock")
	var finalLockBytes []byte
	if lockRaw, err := os.ReadFile(finalLockPath); err == nil {
		var lock v2.Lock
		if err := yaml.Unmarshal(lockRaw, &lock); err != nil {
			return fail("DEPENDENCY_LOCK_INVALID", "Produced Chart.lock is invalid.")
		}
		for _, ld := range lock.Dependencies {
			if orig, ok := aliasToOriginal[ld.Repository]; ok {
				ld.Repository = orig
			}
		}
		if digestStr, derr := hashLockReq(parentChart.Metadata.Dependencies, lock.Dependencies); derr == nil {
			lock.Digest = digestStr
		}
		finalLockBytes, err = yaml.Marshal(&lock)
		if err != nil {
			return fail("INTERNAL_ERROR", "Could not serialize final Chart.lock.")
		}
		if err := os.WriteFile(finalLockPath, finalLockBytes, 0600); err != nil {
			return fail("INTERNAL_ERROR", "Could not write final Chart.lock.")
		}
	}

	// Reload assembled chart from scratch & package cleanly!
	assembledChart, err := loader.LoadDir(chartDir)
	if err != nil {
		return fail("CHART_INVALID", "Assembled chart with dependencies failed Helm reload.")
	}
	if req.SourceDateEpochSeconds != nil {
		assembledChart.StampModTimes(time.Unix(*req.SourceDateEpochSeconds, 0))
	}
	pkgDir := filepath.Join(scratch, "pkg")
	if err := os.MkdirAll(pkgDir, 0700); err != nil {
		return fail("INTERNAL_ERROR", "Could not create scratch package dir.")
	}
	savedPath, err := v2util.Save(assembledChart, pkgDir)
	if err != nil {
		return fail("PACKAGE_ERROR", "Could not package assembled chart.")
	}
	archiveBytes, err := readLocalFileBounded(savedPath, maxArchiveBytes)
	if err != nil {
		if errors.Is(err, errChartLimit) {
			return fail("OUTPUT_LIMIT", "Assembled chart archive exceeds 8 MiB limit.")
		}
		return fail("PACKAGE_ERROR", "Could not read assembled chart archive.")
	}
	// Extract the exact Chart.lock bytes written into the saved .tgz archive so
	// lockYaml and lockSha256 are 100% byte-identical to archive contents.
	if packed, perr := readChartArchiveBytes(ctx, archiveBytes, ""); perr == nil {
		if packedLock := findCapturedFile(packed.Files, "Chart.lock"); len(packedLock) > 0 {
			finalLockBytes = packedLock
		}
	}
	fileName := filepath.Base(savedPath)
	sources := make([]depEvidenceDTO, 0)
	for j, art := range artifacts {
		if usedArtifact[j] {
			sources = append(sources, depEvidenceDTO{
				Name:       art.name,
				Version:    art.version,
				Repository: art.repoURL,
				SHA256:     art.sha256,
			})
		}
	}
	slices.SortFunc(sources, func(a, b depEvidenceDTO) int {
		if c := strings.Compare(a.Name, b.Name); c != 0 {
			return c
		}
		return strings.Compare(a.Version, b.Version)
	})
	res := depResult{
		Archive: packageResult{
			FileName: fileName,
			Archive:  archiveBytes,
			SHA256:   sha256Hex(archiveBytes),
		},
		Sources: sources,
	}
	if len(finalLockBytes) > 0 {
		res.LockYAML = string(finalLockBytes)
		res.LockSHA256 = sha256Hex(finalLockBytes)
	}
	return okEnvelope(res)
}

func packageAssembledChart(ctx context.Context, parent *capturedChart, sources []depEvidenceDTO, epoch *int64) envelope {
	scratch, err := newScratchDirectory()
	if err != nil {
		return fail("INTERNAL_ERROR", "Could not allocate private scratch directory.")
	}
	defer os.RemoveAll(scratch)
	ch := parent.Chart
	if epoch != nil {
		ch.StampModTimes(time.Unix(*epoch, 0))
	}
	savedPath, err := v2util.Save(ch, scratch)
	if err != nil {
		return fail("PACKAGE_ERROR", "Could not package chart.")
	}
	archiveBytes, err := readLocalFileBounded(savedPath, maxArchiveBytes)
	if err != nil {
		return fail("PACKAGE_ERROR", "Could not read packaged chart.")
	}
	if sources == nil {
		sources = []depEvidenceDTO{}
	}
	return okEnvelope(depResult{
		Archive: packageResult{
			FileName: filepath.Base(savedPath),
			Archive:  archiveBytes,
			SHA256:   sha256Hex(archiveBytes),
		},
		Sources: sources,
	})
}

func findCapturedFile(files []capturedFile, name string) []byte {
	for _, f := range files {
		if f.Name == name {
			return f.Data
		}
	}
	return nil
}

func hashLockReq(req, lock []*v2.Dependency) (string, error) {
	data, err := json.Marshal([2][]*v2.Dependency{req, lock})
	if err != nil {
		return "", err
	}
	return "sha256:" + sha256Hex(data), nil
}
