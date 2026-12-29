// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"errors"
	"os"
	"path/filepath"
)

// The parent temp directory is process-trusted configuration. Resolve it once
// and reject network/device paths; do not materialize chart contents there
// directly. Each operation creates a private, randomly named child.
func scratchBase() (string, error) {
	base := os.TempDir()
	if !localChartPath(base) {
		return "", errors.New("invalid scratch base")
	}
	base, err := filepath.EvalSymlinks(base)
	if err != nil || !localChartPath(base) {
		return "", errors.New("invalid scratch base")
	}
	stat, err := os.Stat(base)
	if err != nil || !stat.IsDir() {
		return "", errors.New("invalid scratch base")
	}
	return base, nil
}
