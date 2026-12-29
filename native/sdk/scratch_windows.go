// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"crypto/rand"
	"errors"
	"os"
	"path/filepath"
	"unsafe"

	"golang.org/x/sys/windows"
)

func newScratchDirectory() (string, error) {
	base, err := scratchBase()
	if err != nil {
		return "", err
	}
	user, err := windows.GetCurrentProcessToken().GetTokenUser()
	if err != nil {
		return "", err
	}
	owner := user.User.Sid
	if !owner.IsValid() {
		return "", errors.New("invalid process owner")
	}
	// Protected DACL with exactly one ACE: owner full rights, inherited by
	// children. Set both owner and DACL when creating the directory. Creating
	// an unrestricted directory and tightening permissions later is unsafe.
	sd, err := windows.SecurityDescriptorFromString("O:" + owner.String() + "D:P(A;OICI;FA;;;" + owner.String() + ")")
	if err != nil {
		return "", err
	}
	sa := &windows.SecurityAttributes{Length: uint32(unsafe.Sizeof(windows.SecurityAttributes{})), SecurityDescriptor: sd}
	for range 8 {
		dir := filepath.Join(base, "helm-sdk-"+rand.Text())
		name, err := windows.UTF16PtrFromString(dir)
		if err != nil {
			return "", err
		}
		if err = windows.CreateDirectory(name, sa); errors.Is(err, windows.ERROR_ALREADY_EXISTS) {
			continue
		} else if err != nil {
			return "", err
		}
		// Require that the volume actually honored the security descriptor
		// (not, for example, FAT). Do not write content before verifying it.
		if err := verifyPrivateDirectory(dir, owner); err != nil {
			_ = os.Remove(dir)
			return "", err
		}
		return dir, nil
	}
	return "", errors.New("private scratch directory unavailable")
}

func verifyPrivateDirectory(dir string, owner *windows.SID) error {
	failed := errors.New("private scratch ACL unavailable")
	info, err := os.Lstat(dir)
	if err != nil || !info.IsDir() || info.Mode()&os.ModeSymlink != 0 {
		return failed
	}
	sd, err := windows.GetNamedSecurityInfo(dir, windows.SE_FILE_OBJECT, windows.DACL_SECURITY_INFORMATION|windows.OWNER_SECURITY_INFORMATION)
	if err != nil {
		return failed
	}
	actual, _, err := sd.Owner()
	if err != nil || actual == nil || !actual.Equals(owner) {
		return failed
	}
	control, _, err := sd.Control()
	if err != nil || control&windows.SE_DACL_PROTECTED == 0 {
		return failed
	}
	dacl, _, err := sd.DACL()
	if err != nil || dacl == nil || dacl.AceCount != 1 {
		return failed
	}
	var ace *windows.ACCESS_ALLOWED_ACE
	if windows.GetAce(dacl, 0, &ace) != nil || ace == nil ||
		ace.Header.AceType != windows.ACCESS_ALLOWED_ACE_TYPE ||
		ace.Header.AceFlags != windows.OBJECT_INHERIT_ACE|windows.CONTAINER_INHERIT_ACE ||
		ace.Mask != 0x001f01ff { // FILE_ALL_ACCESS
		return failed
	}
	grantedSID := (*windows.SID)(unsafe.Pointer(&ace.SidStart))
	if !grantedSID.IsValid() || !grantedSID.Equals(owner) {
		return failed
	}
	return nil
}
