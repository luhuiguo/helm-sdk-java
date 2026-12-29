// SPDX-License-Identifier: Apache-2.0

//go:build unix

package sdk

import (
	"errors"
	"os"
	"syscall"
)

func newScratchDirectory() (string, error) {
	base, err := scratchBase()
	if err != nil {
		return "", err
	}
	info, err := os.Stat(base)
	if err != nil {
		return "", err
	}
	stat, ok := info.Sys().(*syscall.Stat_t)
	if !ok || (stat.Uid != uint32(os.Geteuid()) && stat.Uid != 0) ||
		(info.Mode().Perm()&0022 != 0 && info.Mode()&os.ModeSticky == 0) {
		return "", errors.New("scratch base is not private or sticky")
	}
	// MkdirTemp establishes mode 0700 in the mkdir syscall, not afterward.
	dir, err := os.MkdirTemp(base, "helm-sdk-")
	if err != nil {
		return "", err
	}
	if info, err := os.Lstat(dir); err != nil || !info.IsDir() || info.Mode().Perm() != 0700 {
		_ = os.Remove(dir)
		return "", errors.New("private scratch directory unavailable")
	}
	return dir, nil
}
