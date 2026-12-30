// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"maps"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"time"
	"unicode/utf8"

	"helm.sh/helm/v4/pkg/chart/common"
	"helm.sh/helm/v4/pkg/chart/loader/archive"
	v2 "helm.sh/helm/v4/pkg/chart/v2"
	"helm.sh/helm/v4/pkg/chart/v2/loader"
	"helm.sh/helm/v4/pkg/ignore"
	"helm.sh/helm/v4/pkg/strvals"
)

var (
	namespacePattern      = regexp.MustCompile(`^[a-z0-9]([-a-z0-9]*[a-z0-9])?$`)
	sha256Pattern         = regexp.MustCompile(`^[0-9a-f]{64}$`)
	packageNamePattern    = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$`)
	packageVersionPattern = regexp.MustCompile(`^v?[0-9][0-9A-Za-z.+-]{0,127}$`)

	errChartNotFound   = errors.New("chart path not found")
	errChartInvalid    = errors.New("invalid chart")
	errChartLimit      = errors.New("chart exceeds size limits")
	errDigestMismatch  = errors.New("chart digest mismatch")
	errInvalidValues   = errors.New("invalid values")
	errArchiveInvalid  = errors.New("invalid chart archive")
	errArchiveLimit    = errors.New("archive exceeds size limits")
	errWindowsReserved = map[string]bool{
		"con": true, "prn": true, "aux": true, "nul": true,
		"com1": true, "com2": true, "com3": true, "com4": true, "com5": true,
		"com6": true, "com7": true, "com8": true, "com9": true,
		"lpt1": true, "lpt2": true, "lpt3": true, "lpt4": true, "lpt5": true,
		"lpt6": true, "lpt7": true, "lpt8": true, "lpt9": true,
	}
)

// chartInput unifies local unpacked directories, local .tgz paths, and in-memory .tgz bytes.
type chartInput struct {
	Type          string `json:"type"`
	Path          string `json:"path,omitempty"`
	ArchiveBase64 string `json:"archiveBase64,omitempty"`
	SHA256        string `json:"sha256,omitempty"`
}

// setFileInput carries a bounded UTF-8 file value up to 2 MiB (equivalent to --set-file key=path).
type setFileInput struct {
	Key     string `json:"key"`
	Content string `json:"content"`
}

// valuesInput unifies YAML strings, layered YAML documents, JSON maps, and Helm strvals overrides.
type valuesInput struct {
	YAML       string         `json:"yaml,omitempty"`
	YAMLList   []string       `json:"yamlList,omitempty"`
	Values     map[string]any `json:"values,omitempty"`
	Set        []string       `json:"set,omitempty"`
	SetString  []string       `json:"setString,omitempty"`
	SetJSON    []string       `json:"setJson,omitempty"`
	SetFiles   []setFileInput `json:"setFiles,omitempty"`
	SetLiteral []string       `json:"setLiteral,omitempty"`
}

type capturedFile struct {
	Name    string
	Data    []byte
	ModTime time.Time
}

type capturedChart struct {
	Files      []capturedFile
	Dirs       []string
	ArchiveRaw []byte
	ArchiveSHA string
	Chart      *v2.Chart
}

func localChartPath(p string) bool {
	if p == "" || len(p) > 4096 || strings.ContainsRune(p, 0) {
		return false
	}
	if !filepath.IsAbs(p) {
		return false
	}
	slashed := strings.ReplaceAll(p, "\\", "/")
	if strings.HasPrefix(slashed, "//") {
		return false
	}
	return utf8.ValidString(p)
}

func portableName(segment string) bool {
	if segment == "" || segment == "." || segment == ".." || len(segment) > 255 {
		return false
	}
	if strings.ContainsAny(segment, "\\/:*?\"<>|") {
		return false
	}
	for _, r := range segment {
		if r < 32 || r == 127 {
			return false
		}
	}
	base := strings.ToLower(strings.SplitN(segment, ".", 2)[0])
	if errWindowsReserved[base] {
		return false
	}
	if strings.HasSuffix(segment, ".") || strings.HasSuffix(segment, " ") {
		return false
	}
	return true
}

func validRelativePath(name string) bool {
	if name == "" || strings.HasPrefix(name, "/") || path.Clean(name) != name {
		return false
	}
	parts := strings.Split(name, "/")
	if len(parts) > maxChartDepth {
		return false
	}
	for _, part := range parts {
		if part == "" || part == "." || part == ".." {
			return false
		}
		if strings.ContainsAny(part, "\\\x00") {
			return false
		}
	}
	return true
}

func isTextChartPath(rel string) bool {
	lower := strings.ToLower(rel)
	base := path.Base(lower)
	return base == "chart.yaml" || base == "chart.lock" || base == "values.yaml" ||
		base == "values.schema.json" || base == ".helmignore" ||
		strings.HasPrefix(lower, "templates/") || strings.HasPrefix(lower, "crds/") ||
		strings.HasPrefix(base, "readme") || strings.HasSuffix(lower, ".yaml") ||
		strings.HasSuffix(lower, ".yml") || strings.HasSuffix(lower, ".tpl")
}

func readBoundedRegular(root *os.Root, rel string, limit int64) ([]byte, time.Time, error) {
	fi, err := root.Lstat(rel)
	if err != nil {
		return nil, time.Time{}, err
	}
	if !fi.Mode().IsRegular() {
		return nil, time.Time{}, errChartInvalid
	}
	if fi.Size() > limit {
		return nil, time.Time{}, errChartLimit
	}
	f, err := root.Open(rel)
	if err != nil {
		return nil, time.Time{}, err
	}
	defer f.Close()
	buf := make([]byte, 0, min(fi.Size(), limit))
	chunk := make([]byte, 32*1024)
	for {
		n, rerr := f.Read(chunk)
		if n > 0 {
			if int64(len(buf)+n) > limit {
				return nil, time.Time{}, errChartLimit
			}
			buf = append(buf, chunk[:n]...)
		}
		if errors.Is(rerr, io.EOF) {
			break
		}
		if rerr != nil {
			return nil, time.Time{}, rerr
		}
	}
	return buf, fi.ModTime(), nil
}

func readLocalFileBounded(absPath string, limit int64) ([]byte, error) {
	if !localChartPath(absPath) {
		return nil, errChartInvalid
	}
	clean := filepath.Clean(absPath)
	dir := filepath.Dir(clean)
	base := filepath.Base(clean)
	root, err := os.OpenRoot(dir)
	if err != nil {
		if os.IsNotExist(err) {
			return nil, errChartNotFound
		}
		return nil, errChartInvalid
	}
	defer root.Close()
	data, _, err := readBoundedRegular(root, base, limit)
	if err != nil {
		if os.IsNotExist(err) {
			return nil, errChartNotFound
		}
		return nil, err
	}
	return data, nil
}

// captureChartDirectory walks an unpacked local chart directory safely via os.OpenRoot,
// rejecting symlinks/special files and honoring .helmignore, without corrupting binary files.
func captureChartDirectory(ctx context.Context, dirPath string) (*capturedChart, error) {
	if !localChartPath(dirPath) {
		return nil, errChartInvalid
	}
	info, err := os.Lstat(dirPath)
	if err != nil {
		if os.IsNotExist(err) {
			return nil, errChartNotFound
		}
		return nil, errChartInvalid
	}
	if !info.IsDir() || info.Mode()&os.ModeSymlink != 0 {
		return nil, errChartInvalid
	}
	root, err := os.OpenRoot(dirPath)
	if err != nil {
		return nil, errChartInvalid
	}
	defer root.Close()

	rules := ignore.Empty()
	if ignoreData, _, err := readBoundedRegular(root, ignore.HelmIgnore, 256<<10); err == nil {
		if parsed, perr := ignore.Parse(bytes.NewReader(ignoreData)); perr == nil {
			rules = parsed
		} else {
			return nil, errChartInvalid
		}
	} else if !os.IsNotExist(err) {
		return nil, err
	}
	rules.AddDefaults()

	out := &capturedChart{}
	totalBytes := 0
	totalEntries := 0

	var walk func(relDir string, depth int) error
	walk = func(relDir string, depth int) error {
		if err := ctx.Err(); err != nil {
			return err
		}
		if depth > maxChartDepth {
			return errChartLimit
		}
		openTarget := "."
		if relDir != "" {
			openTarget = filepath.FromSlash(relDir)
		}
		f, err := root.Open(openTarget)
		if err != nil {
			return errChartInvalid
		}
		defer f.Close()

		entries, err := f.ReadDir(-1)
		if err != nil {
			return errChartInvalid
		}
		slices.SortFunc(entries, func(a, b os.DirEntry) int {
			return strings.Compare(a.Name(), b.Name())
		})

		for _, entry := range entries {
			if err := ctx.Err(); err != nil {
				return err
			}
			name := entry.Name()
			if name == "" || name == "." || name == ".." || strings.ContainsAny(name, "/\\\x00") {
				return errChartInvalid
			}
			rel := name
			if relDir != "" {
				rel = relDir + "/" + name
			}
			fi, err := root.Lstat(filepath.FromSlash(rel))
			if err != nil {
				return errChartInvalid
			}
			if rules.Ignore(rel, fi) {
				continue
			}
			if fi.Mode()&os.ModeSymlink != 0 {
				return errChartInvalid
			}
			totalEntries++
			if totalEntries > maxChartEntries {
				return errChartLimit
			}
			if fi.IsDir() {
				out.Dirs = append(out.Dirs, rel)
				if err := walk(rel, depth+1); err != nil {
					return err
				}
				continue
			}
			if !fi.Mode().IsRegular() {
				return errChartInvalid
			}
			remaining := int64(maxChartBytes - totalBytes)
			if remaining < 0 {
				return errChartLimit
			}
			data, modTime, err := readBoundedRegular(root, filepath.FromSlash(rel), min(int64(maxFileBytes), remaining))
			if err != nil {
				return err
			}
			totalBytes += len(data)
			out.Files = append(out.Files, capturedFile{Name: rel, Data: data, ModTime: modTime})
		}
		return nil
	}

	if err := walk("", 0); err != nil {
		return nil, err
	}
	return out, nil
}

// readChartArchiveBytes validates and unpacks a .tgz chart archive in a SINGLE pass.
// It accepts standard real-world Helm/tar/bsdtar archives (including TypeDir, normal
// file modes, uid/gid, standard/bsdtar PAX headers, and leading ./ segments) while
// blocking path traversal, symlinks, special files, duplicate paths, and gzip bombs.
func readChartArchiveBytes(ctx context.Context, raw []byte, expectedSHA string) (*capturedChart, error) {
	if len(raw) == 0 {
		return nil, errArchiveInvalid
	}
	if len(raw) > maxArchiveBytes {
		return nil, errArchiveLimit
	}
	actualSHA := sha256Hex(raw)
	if expectedSHA != "" {
		if !sha256Pattern.MatchString(expectedSHA) {
			return nil, errDigestMismatch
		}
		if actualSHA != expectedSHA {
			return nil, errDigestMismatch
		}
	}

	gz, err := gzip.NewReader(bytes.NewReader(raw))
	if err != nil {
		return nil, errArchiveInvalid
	}
	defer gz.Close()

	tr := tar.NewReader(io.LimitReader(gz, maxTarBytes+1))
	out := &capturedChart{
		ArchiveRaw: bytes.Clone(raw),
		ArchiveSHA: actualSHA,
	}
	seenFiles := map[string]struct{}{}
	rootPrefix := ""
	totalBytes := 0
	totalEntries := 0

	for {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
		hdr, err := tr.Next()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return nil, errArchiveInvalid
		}
		// Skip PAX global/extended metadata records if surfaced.
		if hdr.Typeflag == tar.TypeXHeader || hdr.Typeflag == tar.TypeXGlobalHeader {
			continue
		}
		totalEntries++
		if totalEntries > maxChartEntries {
			return nil, errArchiveLimit
		}
		cleaned := strings.TrimPrefix(strings.ReplaceAll(hdr.Name, "\\", "/"), "./")
		cleaned = strings.TrimSuffix(cleaned, "/")
		if cleaned == "" || cleaned == "." {
			if hdr.Typeflag == tar.TypeDir {
				continue
			}
			return nil, errArchiveInvalid
		}
		if strings.HasPrefix(cleaned, "/") || strings.Contains(cleaned, "..") {
			for _, seg := range strings.Split(cleaned, "/") {
				if seg == ".." {
					return nil, errArchiveInvalid
				}
			}
			if strings.HasPrefix(cleaned, "/") {
				return nil, errArchiveInvalid
			}
		}

		// Handle directories cleanly (including root chart directory).
		if hdr.Typeflag == tar.TypeDir {
			parts := strings.SplitN(cleaned, "/", 2)
			if rootPrefix == "" {
				rootPrefix = parts[0]
			} else if parts[0] != rootPrefix {
				return nil, errArchiveInvalid
			}
			if len(parts) == 2 && parts[1] != "" {
				relDir := path.Clean(parts[1])
				if !validRelativePath(relDir) {
					return nil, errArchiveInvalid
				}
				if !slices.Contains(out.Dirs, relDir) {
					out.Dirs = append(out.Dirs, relDir)
				}
			}
			continue
		}

		// Only regular files allowed (reject symlinks, hardlinks, FIFOs, devices).
		if hdr.Typeflag != tar.TypeReg && hdr.Typeflag != tar.TypeRegA {
			return nil, errArchiveInvalid
		}
		if hdr.Size < 0 || hdr.Size > maxFileBytes {
			return nil, errArchiveLimit
		}
		parts := strings.SplitN(cleaned, "/", 2)
		if len(parts) != 2 || parts[0] == "" || parts[1] == "" {
			return nil, errArchiveInvalid
		}
		if rootPrefix == "" {
			rootPrefix = parts[0]
		} else if parts[0] != rootPrefix {
			return nil, errArchiveInvalid
		}
		rel := path.Clean(parts[1])
		if !validRelativePath(rel) {
			return nil, errArchiveInvalid
		}
		if _, dup := seenFiles[rel]; dup {
			return nil, errArchiveInvalid
		}
		seenFiles[rel] = struct{}{}

		if totalBytes+int(hdr.Size) > maxChartBytes {
			return nil, errArchiveLimit
		}
		data := make([]byte, hdr.Size)
		if _, err := io.ReadFull(tr, data); err != nil {
			return nil, errArchiveInvalid
		}
		totalBytes += len(data)
		out.Files = append(out.Files, capturedFile{Name: rel, Data: data, ModTime: hdr.ModTime})
	}

	if len(out.Files) == 0 {
		return nil, errArchiveInvalid
	}
	return out, nil
}

func captureChartInput(ctx context.Context, in chartInput) (*capturedChart, error) {
	switch in.Type {
	case "DIRECTORY":
		if in.SHA256 != "" || in.ArchiveBase64 != "" {
			return nil, errChartInvalid
		}
		return captureChartDirectory(ctx, in.Path)
	case "ARCHIVE_PATH":
		if in.ArchiveBase64 != "" {
			return nil, errChartInvalid
		}
		raw, err := readLocalFileBounded(in.Path, maxArchiveBytes)
		if err != nil {
			return nil, err
		}
		return readChartArchiveBytes(ctx, raw, in.SHA256)
	case "ARCHIVE_BYTES":
		if in.Path != "" || in.ArchiveBase64 == "" {
			return nil, errChartInvalid
		}
		raw, err := decodeStrictBase64(in.ArchiveBase64, maxArchiveBytes)
		if err != nil {
			return nil, err
		}
		return readChartArchiveBytes(ctx, raw, in.SHA256)
	default:
		return nil, errChartInvalid
	}
}

func decodeStrictBase64(encoded string, maxDecoded int) ([]byte, error) {
	if encoded == "" {
		return nil, errArchiveInvalid
	}
	maxChars := (maxDecoded + 2) / 3 * 4
	if len(encoded) > maxChars {
		return nil, errArchiveLimit
	}
	raw, err := base64.StdEncoding.DecodeString(encoded)
	if err != nil {
		return nil, errArchiveInvalid
	}
	if len(raw) > maxDecoded {
		return nil, errArchiveLimit
	}
	return raw, nil
}

func loadHelmChart(ctx context.Context, in chartInput) (*capturedChart, error) {
	captured, err := captureChartInput(ctx, in)
	if err != nil {
		return nil, err
	}
	buffered := make([]*archive.BufferedFile, 0, len(captured.Files))
	for _, f := range captured.Files {
		data := f.Data
		// Strip UTF-8 BOM only from text/YAML/template metadata files, never binary files/.
		if isTextChartPath(f.Name) {
			data = bytes.TrimPrefix(data, []byte{0xEF, 0xBB, 0xBF})
		}
		buffered = append(buffered, &archive.BufferedFile{
			Name:    f.Name,
			Data:    data,
			ModTime: f.ModTime,
		})
	}
	ch, err := loader.LoadFiles(buffered)
	if err != nil {
		return nil, fmt.Errorf("%w: %v", errChartInvalid, err)
	}
	if ch == nil || ch.Metadata == nil {
		return nil, errChartInvalid
	}
	captured.Chart = ch
	return captured, nil
}

func materializeChart(captured *capturedChart, dir string) error {
	root, err := os.OpenRoot(dir)
	if err != nil {
		return err
	}
	defer root.Close()
	dirs := slices.Clone(captured.Dirs)
	for _, f := range captured.Files {
		d := path.Dir(f.Name)
		for d != "." && d != "/" && d != "" {
			if !slices.Contains(dirs, d) {
				dirs = append(dirs, d)
			}
			d = path.Dir(d)
		}
	}
	slices.SortFunc(dirs, func(a, b string) int {
		da, db := strings.Count(a, "/"), strings.Count(b, "/")
		if da != db {
			return da - db
		}
		return strings.Compare(a, b)
	})
	for _, d := range dirs {
		if !validRelativePath(d) {
			return errChartInvalid
		}
		if err := root.Mkdir(filepath.FromSlash(d), 0700); err != nil && !os.IsExist(err) {
			return err
		}
	}
	for _, f := range captured.Files {
		if !validRelativePath(f.Name) {
			return errChartInvalid
		}
		name := filepath.FromSlash(f.Name)
		target, err := root.OpenFile(name, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
		if err != nil {
			return err
		}
		n, werr := target.Write(f.Data)
		cerr := target.Close()
		if werr != nil || cerr != nil || n != len(f.Data) {
			return io.ErrShortWrite
		}
		if !f.ModTime.IsZero() {
			_ = root.Chtimes(name, f.ModTime, f.ModTime)
		}
	}
	return nil
}

// resolveValues merges layered YAML strings, structured map values, and Helm strvals
// overrides using official Helm v4.3.3 loader.MergeMaps and pkg/cli/values/options.go
// precedence (YAML -> structured values map -> --set-json -> --set -> --set-string ->
// --set-file -> --set-literal), preserving explicit null markers until chart defaults
// are coalesced.
func resolveValues(in *valuesInput) (map[string]any, error) {
	if in == nil {
		return map[string]any{}, nil
	}
	merged := map[string]any{}
	totalBytes := 0

	applyYAML := func(raw string) error {
		if raw == "" {
			return nil
		}
		totalBytes += len(raw)
		if totalBytes > maxValuesBytes {
			return fmt.Errorf("%w: values exceed 2 MiB limit", errChartLimit)
		}
		parsed, err := loader.LoadValues(bytes.NewBufferString(raw))
		if err != nil {
			return fmt.Errorf("%w: YAML mapping parse error", errInvalidValues)
		}
		merged = loader.MergeMaps(merged, parsed)
		return nil
	}

	if err := applyYAML(in.YAML); err != nil {
		return nil, err
	}
	for _, doc := range in.YAMLList {
		if err := applyYAML(doc); err != nil {
			return nil, err
		}
	}
	if len(in.Values) > 0 {
		cloned := deepCloneMap(in.Values)
		merged = loader.MergeMaps(merged, cloned)
	}
	for _, expr := range in.SetJSON {
		if len(expr) > 256<<10 {
			return nil, errChartLimit
		}
		trimmed := strings.TrimSpace(expr)
		if strings.HasPrefix(trimmed, "{") {
			var jsonMap map[string]any
			if err := json.Unmarshal([]byte(trimmed), &jsonMap); err != nil || jsonMap == nil {
				return nil, fmt.Errorf("%w: invalid --set-json object", errInvalidValues)
			}
			merged = loader.MergeMaps(merged, jsonMap)
		} else if err := strvals.ParseJSON(expr, merged); err != nil {
			return nil, fmt.Errorf("%w: invalid --set-json expression", errInvalidValues)
		}
	}
	for _, expr := range in.Set {
		if len(expr) > 64<<10 {
			return nil, errChartLimit
		}
		if err := strvals.ParseInto(expr, merged); err != nil {
			return nil, fmt.Errorf("%w: invalid --set expression", errInvalidValues)
		}
	}
	for _, expr := range in.SetString {
		if len(expr) > 64<<10 {
			return nil, errChartLimit
		}
		if err := strvals.ParseIntoString(expr, merged); err != nil {
			return nil, fmt.Errorf("%w: invalid --set-string expression", errInvalidValues)
		}
	}
	totalSetFileBytes := 0
	for _, entry := range in.SetFiles {
		if strings.TrimSpace(entry.Key) == "" || len(entry.Key) > 4096 || strings.ContainsAny(entry.Key, "=\x00") {
			return nil, fmt.Errorf("%w: invalid --set-file key", errInvalidValues)
		}
		if len(entry.Content) > maxValuesBytes {
			return nil, errChartLimit
		}
		totalSetFileBytes += len(entry.Key) + len(entry.Content)
		if totalSetFileBytes > 8<<20 {
			return nil, errChartLimit
		}
		if err := strvals.ParseLiteralInto(entry.Key+"="+entry.Content, merged); err != nil {
			return nil, fmt.Errorf("%w: invalid --set-file entry", errInvalidValues)
		}
	}
	for _, expr := range in.SetLiteral {
		if len(expr) > 64<<10 {
			return nil, errChartLimit
		}
		if err := strvals.ParseLiteralInto(expr, merged); err != nil {
			return nil, fmt.Errorf("%w: invalid --set-literal expression", errInvalidValues)
		}
	}
	if merged == nil {
		merged = map[string]any{}
	}
	return merged, nil
}

func deepCloneMap(src map[string]any) map[string]any {
	if src == nil {
		return nil
	}
	dst := make(map[string]any, len(src))
	for k, v := range src {
		dst[k] = deepCloneAny(v)
	}
	return dst
}

func deepCloneAny(v any) any {
	switch x := v.(type) {
	case map[string]any:
		return deepCloneMap(x)
	case []any:
		out := make([]any, len(x))
		for i, elem := range x {
			out[i] = deepCloneAny(elem)
		}
		return out
	default:
		return v
	}
}

func chartErrorEnvelope(err error) envelope {
	switch {
	case errors.Is(err, context.Canceled):
		return fail("CANCELLED", "Operation was cancelled.")
	case errors.Is(err, context.DeadlineExceeded):
		return fail("TIMEOUT", "Operation timed out.")
	case errors.Is(err, errChartNotFound):
		return fail("CHART_NOT_FOUND", "Chart path was not found.")
	case errors.Is(err, errDigestMismatch):
		return fail("CHART_DIGEST_MISMATCH", "Chart archive SHA-256 digest did not match expected pin.")
	case errors.Is(err, errChartLimit), errors.Is(err, errArchiveLimit):
		return fail("INPUT_LIMIT", "Chart or values input exceeds configured size limits.")
	case errors.Is(err, errInvalidValues):
		return fail("INVALID_VALUES", "Values input must be valid YAML/JSON mappings or strvals expressions.")
	case errors.Is(err, errArchiveInvalid):
		return fail("CHART_INVALID", "Chart archive is malformed or contains disallowed tar entries.")
	default:
		return fail("CHART_INVALID", "Chart could not be loaded as a valid Helm chart.")
	}
}

func cloneStringMap(m map[string]string) map[string]string {
	if len(m) == 0 {
		return nil
	}
	return maps.Clone(m)
}

func parseKubeVersion(raw string) (*common.KubeVersion, error) {
	if raw == "" {
		return nil, nil
	}
	kv, err := common.ParseKubeVersion(raw)
	if err != nil {
		return nil, err
	}
	return kv, nil
}
