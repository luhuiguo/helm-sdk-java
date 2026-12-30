// SPDX-License-Identifier: Apache-2.0

package sdk

import (
	"bytes"
	"context"
	"crypto"
	"crypto/ecdsa"
	"crypto/ed25519"
	"crypto/rsa"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"slices"
	"strings"
	"time"

	"github.com/ProtonMail/go-crypto/openpgp"
	"github.com/ProtonMail/go-crypto/openpgp/armor"
	"github.com/ProtonMail/go-crypto/openpgp/clearsign"
	pgpecdsa "github.com/ProtonMail/go-crypto/openpgp/ecdsa"
	pgped25519 "github.com/ProtonMail/go-crypto/openpgp/ed25519"
	pgped448 "github.com/ProtonMail/go-crypto/openpgp/ed448"
	pgpeddsa "github.com/ProtonMail/go-crypto/openpgp/eddsa"
	"github.com/ProtonMail/go-crypto/openpgp/packet"
	"helm.sh/helm/v4/pkg/provenance"
	"sigs.k8s.io/yaml"
)

const (
	maxKeyBytes        = 2 << 20
	maxPassphraseBytes = 4096
)

// --- verifyProvenance ---

type verifyProvenanceRequest struct {
	Chart                        chartInput `json:"chart"`
	ExpectedFileName             string     `json:"expectedFileName"`
	ProvenanceBase64             string     `json:"provenanceBase64,omitempty"`
	ProvenancePath               string     `json:"provenancePath,omitempty"`
	PublicKeyBase64              string     `json:"publicKeyBase64,omitempty"`
	PublicKeyPath                string     `json:"publicKeyPath,omitempty"`
	ExpectedSignerFingerprint    string     `json:"expectedSignerFingerprint,omitempty"`
	VerificationTimeEpochSeconds *int64     `json:"verificationTimeEpochSeconds,omitempty"`
}

type verifyProvenanceResult struct {
	Verified           bool     `json:"verified"`
	FileName           string   `json:"fileName"`
	ChartName          string   `json:"chartName"`
	ChartVersion       string   `json:"chartVersion"`
	ChartSHA256        string   `json:"chartSha256"`
	ProvenanceSHA256   string   `json:"provenanceSha256"`
	PrimaryFingerprint string   `json:"primaryFingerprint"`
	SigningFingerprint string   `json:"signingFingerprint"`
	SignerIdentities   []string `json:"signerIdentities,omitempty"`
}

const (
	kbxBlobTypeHeader    = 1
	kbxBlobTypeOpenPGP   = 2
	kbxBlobFlagEphemeral = 0x0002
	kbxMinBlobLen        = 5
	kbxOpenPGPHeaderLen  = 16
)

func isKeyboxData(data []byte) bool {
	return len(data) >= 12 && data[4] == kbxBlobTypeHeader && string(data[8:12]) == "KBXf"
}

func extractKeyboxOpenPGPKeys(data []byte) ([]byte, error) {
	var keyblocks bytes.Buffer
	for offset := 0; offset < len(data); {
		rest := data[offset:]
		if len(rest) < kbxMinBlobLen {
			return nil, fmt.Errorf("truncated keybox blob header at offset %d", offset)
		}
		blobLen := binary.BigEndian.Uint32(rest)
		if blobLen < kbxMinBlobLen || uint64(blobLen) > uint64(len(rest)) {
			return nil, fmt.Errorf("invalid keybox blob length at offset %d", offset)
		}
		blob := rest[:blobLen]
		if blob[4] == kbxBlobTypeOpenPGP {
			if len(blob) < kbxOpenPGPHeaderLen {
				return nil, fmt.Errorf("truncated OpenPGP keybox blob at offset %d", offset)
			}
			flags := binary.BigEndian.Uint16(blob[6:])
			keyOffset := binary.BigEndian.Uint32(blob[8:])
			keyLen := binary.BigEndian.Uint32(blob[12:])
			if uint64(keyOffset)+uint64(keyLen) > uint64(len(blob)) {
				return nil, fmt.Errorf("out-of-range keyblock in keybox blob at offset %d", offset)
			}
			if flags&kbxBlobFlagEphemeral == 0 {
				keyblocks.Write(blob[keyOffset : keyOffset+keyLen])
			}
		}
		offset += int(blobLen)
	}
	if keyblocks.Len() == 0 {
		return nil, errors.New("keybox contains no OpenPGP keys")
	}
	return keyblocks.Bytes(), nil
}

// readKeyRing supports legacy binary OpenPGP keyrings, GnuPG 2.1+ keybox (.kbx)
// images, and concatenated multi-block ASCII-armored keyrings (matching official
// Helm v4 pkg/provenance/sign.go).
func readKeyRing(raw []byte) (openpgp.EntityList, error) {
	if isKeyboxData(raw) {
		extracted, err := extractKeyboxOpenPGPKeys(raw)
		if err != nil {
			return nil, err
		}
		defer clear(extracted)
		return openpgp.ReadKeyRing(bytes.NewReader(extracted))
	}
	trimmed := bytes.TrimSpace(raw)
	if bytes.HasPrefix(trimmed, []byte("-----BEGIN PGP")) {
		var ring openpgp.EntityList
		rest := trimmed
		for len(rest) > 0 {
			start := bytes.Index(rest, []byte("-----BEGIN PGP"))
			if start < 0 {
				break
			}
			rest = rest[start:]
			endMarker := bytes.Index(rest, []byte("-----END PGP "))
			if endMarker < 0 {
				return nil, errors.New("unterminated OpenPGP armor block")
			}
			afterEnd := rest[endMarker:]
			lineEnd := bytes.IndexByte(afterEnd, '\n')
			var chunk []byte
			if lineEnd < 0 {
				chunk = rest
				rest = nil
			} else {
				chunk = rest[:endMarker+lineEnd+1]
				rest = rest[endMarker+lineEnd+1:]
			}
			block, err := armor.Decode(bytes.NewReader(chunk))
			if err != nil {
				return nil, err
			}
			if block.Type != openpgp.PublicKeyType && block.Type != openpgp.PrivateKeyType {
				return nil, fmt.Errorf("unexpected OpenPGP armor block type %q", block.Type)
			}
			entities, err := openpgp.ReadKeyRing(block.Body)
			if err != nil {
				return nil, err
			}
			ring = append(ring, entities...)
		}
		if len(ring) == 0 {
			return nil, errors.New("no OpenPGP keys found in armored keyring")
		}
		return ring, nil
	}
	return openpgp.ReadKeyRing(bytes.NewReader(raw))
}

func handleVerifyProvenance(ctx context.Context, raw json.RawMessage) envelope {
	var req verifyProvenanceRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid verifyProvenance request.")
	}
	if req.ExpectedFileName == "" || !portableName(req.ExpectedFileName) {
		return failDetails("INVALID_REQUEST", "Provide a portable expectedFileName.", map[string]string{"field": "expectedFileName"})
	}
	if req.VerificationTimeEpochSeconds != nil && (*req.VerificationTimeEpochSeconds < 0 || *req.VerificationTimeEpochSeconds > maxSourceDateEpoch) {
		return failDetails("INVALID_REQUEST", "verificationTimeEpochSeconds out of valid UTC range.", map[string]string{"field": "verificationTimeEpochSeconds"})
	}
	captured, err := loadHelmChart(ctx, req.Chart)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	if len(captured.ArchiveRaw) == 0 {
		return fail("INVALID_REQUEST", "verifyProvenance requires an archive chart source.")
	}
	provBytes, err := loadOptionalBytesOrFile(req.ProvenanceBase64, req.ProvenancePath, ociProvMaxBytes)
	if err != nil {
		return fail("INVALID_REQUEST", "Could not read provenance input.")
	}
	keyBytes, err := loadOptionalBytesOrFile(req.PublicKeyBase64, req.PublicKeyPath, maxKeyBytes)
	if err != nil {
		return fail("PROVENANCE_KEY_INVALID", "Could not read public key input.")
	}
	defer clear(keyBytes)

	ring, err := readKeyRing(keyBytes)
	if err != nil || len(ring) == 0 {
		return fail("PROVENANCE_KEY_INVALID", "Could not parse OpenPGP public key or keyring.")
	}
	var verifyTime time.Time
	if req.VerificationTimeEpochSeconds != nil {
		verifyTime = time.Unix(*req.VerificationTimeEpochSeconds, 0).UTC()
	} else {
		verifyTime = time.Now().UTC()
	}
	cfg := &packet.Config{
		Time: func() time.Time { return verifyTime },
	}
	res, env := verifyProvenanceInternal(captured.ArchiveRaw, provBytes, req.ExpectedFileName, ring, req.ExpectedSignerFingerprint, cfg)
	if !env.OK {
		return env
	}
	return okEnvelope(res)
}

func verifyProvenanceInternal(
	archiveBytes, provBytes []byte,
	expectedFileName string,
	ring openpgp.EntityList,
	expectedFP string,
	cfg *packet.Config,
) (verifyProvenanceResult, envelope) {
	block, rest := clearsign.Decode(provBytes)
	if block == nil || len(bytes.TrimSpace(rest)) != 0 || block.ArmoredSignature == nil {
		return verifyProvenanceResult{}, fail("PROVENANCE_VERIFICATION_FAILED", "Provenance file is not a single valid OpenPGP clearsigned block.")
	}
	sigBody, err := io.ReadAll(io.LimitReader(block.ArmoredSignature.Body, ociProvMaxBytes))
	if err != nil || len(sigBody) == 0 {
		return verifyProvenanceResult{}, fail("PROVENANCE_VERIFICATION_FAILED", "Could not read OpenPGP signature block.")
	}
	signer, err := openpgp.CheckDetachedSignature(ring, bytes.NewReader(block.Bytes), bytes.NewReader(sigBody), cfg)
	if err != nil || signer == nil || signer.PrimaryKey == nil {
		return verifyProvenanceResult{}, fail("PROVENANCE_VERIFICATION_FAILED", "OpenPGP cryptographic signature verification failed.")
	}

	primaryFP := strings.ToUpper(hex.EncodeToString(signer.PrimaryKey.Fingerprint))
	signingFP := primaryFP
	// Inspect the already-decoded signature packet to detect signing subkey issuance.
	if pkt, perr := packet.Read(bytes.NewReader(sigBody)); perr == nil {
		if sig, ok := pkt.(*packet.Signature); ok {
			if len(sig.IssuerFingerprint) > 0 {
				signingFP = strings.ToUpper(hex.EncodeToString(sig.IssuerFingerprint))
			} else if sig.IssuerKeyId != nil {
				for _, sk := range signer.Subkeys {
					if sk.PublicKey != nil && sk.PublicKey.KeyId == *sig.IssuerKeyId {
						signingFP = strings.ToUpper(hex.EncodeToString(sk.PublicKey.Fingerprint))
						break
					}
				}
			}
		}
	}

	if expectedFP != "" {
		want := strings.ToUpper(strings.TrimSpace(expectedFP))
		if primaryFP != want && signingFP != want {
			return verifyProvenanceResult{}, fail("PROVENANCE_VERIFICATION_FAILED", "Signer fingerprint does not match expectedSignerFingerprint.")
		}
	}

	// Parse signed Helm provenance YAML blocks (Chart.yaml metadata + files/images checksums).
	var meta struct {
		Name    string `json:"name"`
		Version string `json:"version"`
	}
	sums := new(provenance.SumCollection)
	if err := provenance.ParseMessageBlock(block.Plaintext, &meta, sums); err != nil {
		return verifyProvenanceResult{}, fail("PROVENANCE_VERIFICATION_FAILED", "Signed provenance payload is not valid Helm provenance format.")
	}
	if meta.Name == "" || meta.Version == "" || len(sums.Files) == 0 {
		return verifyProvenanceResult{}, fail("PROVENANCE_VERIFICATION_FAILED", "Signed provenance payload is missing required chart metadata or file checksums.")
	}
	expectedSum, ok := sums.Files[expectedFileName]
	if !ok {
		return verifyProvenanceResult{}, fail("PROVENANCE_VERIFICATION_FAILED", "Signed provenance does not contain checksum for expected filename.")
	}
	actualSHA := sha256Hex(archiveBytes)
	if strings.ToLower(strings.TrimPrefix(expectedSum, "sha256:")) != actualSHA {
		return verifyProvenanceResult{}, fail("CHART_DIGEST_MISMATCH", "Signed provenance checksum does not match archive bytes.")
	}
	identities := make([]string, 0, len(signer.Identities))
	for id := range signer.Identities {
		if strings.TrimSpace(id) != "" {
			identities = append(identities, id)
		}
	}
	slices.Sort(identities)
	return verifyProvenanceResult{
		Verified:           true,
		FileName:           expectedFileName,
		ChartName:          meta.Name,
		ChartVersion:       meta.Version,
		ChartSHA256:        actualSHA,
		ProvenanceSHA256:   sha256Hex(provBytes),
		PrimaryFingerprint: primaryFP,
		SigningFingerprint: signingFP,
		SignerIdentities:   identities,
	}, envelope{OK: true}
}

// --- signChart (supports primary keys, signing subkeys & offline GNU dummy primary!) ---

type signChartRequest struct {
	Chart                     chartInput `json:"chart"`
	ExpectedFileName          string     `json:"expectedFileName"`
	PrivateKeyBase64          string     `json:"privateKeyBase64,omitempty"`
	PrivateKeyPath            string     `json:"privateKeyPath,omitempty"`
	Passphrase                string     `json:"passphrase,omitempty"`
	PassphraseFile            string     `json:"passphraseFile,omitempty"`
	RawPassphrase             bool       `json:"rawPassphrase,omitempty"`
	ExpectedSignerFingerprint string     `json:"expectedSignerFingerprint,omitempty"`
}

type signChartResult struct {
	FileName           string `json:"fileName"`
	ChartName          string `json:"chartName"`
	ChartVersion       string `json:"chartVersion"`
	ChartSHA256        string `json:"chartSha256"`
	ProvenanceBase64   []byte `json:"provenanceBase64"`
	ProvenanceSHA256   string `json:"provenanceSha256"`
	PrimaryFingerprint string `json:"primaryFingerprint"`
	SigningFingerprint string `json:"signingFingerprint"`
}

func handleSignChart(ctx context.Context, raw json.RawMessage) envelope {
	var req signChartRequest
	if err := strictDecode(raw, &req); err != nil {
		return fail("INVALID_REQUEST", "Invalid signChart request.")
	}
	if req.ExpectedFileName == "" || !portableName(req.ExpectedFileName) {
		return failDetails("INVALID_REQUEST", "Provide a portable expectedFileName.", map[string]string{"field": "expectedFileName"})
	}
	captured, err := loadHelmChart(ctx, req.Chart)
	if err != nil {
		return chartErrorEnvelope(err)
	}
	if len(captured.ArchiveRaw) == 0 {
		return fail("INVALID_REQUEST", "signChart requires an archive chart source.")
	}

	keyBytes, err := loadOptionalBytesOrFile(req.PrivateKeyBase64, req.PrivateKeyPath, maxKeyBytes)
	if err != nil {
		return fail("PROVENANCE_KEY_INVALID", "Could not read private key input.")
	}
	defer clear(keyBytes)

	var passphrase []byte
	if req.Passphrase != "" && req.PassphraseFile != "" {
		return fail("INVALID_REQUEST", "Specify either passphrase or passphraseFile, not both.")
	}
	if req.Passphrase != "" {
		passphrase = []byte(req.Passphrase)
	} else if req.PassphraseFile != "" {
		passphrase, err = readLocalFileBounded(req.PassphraseFile, maxPassphraseBytes)
		if err != nil {
			return fail("PROVENANCE_KEY_INVALID", "Could not read passphraseFile.")
		}
		if !req.RawPassphrase {
			passphrase = bytes.TrimRight(passphrase, "\r\n")
		}
	}
	defer clear(passphrase)

	ring, err := readKeyRing(keyBytes)
	if err != nil || len(ring) == 0 {
		return fail("PROVENANCE_KEY_INVALID", "Could not parse OpenPGP private key.")
	}
	entity, signingKey, err := selectSigningKey(ring, req.ExpectedSignerFingerprint, time.Now().UTC())
	if err != nil {
		return fail("PROVENANCE_KEY_INVALID", err.Error())
	}
	defer zeroPrivateKey(signingKey)

	if signingKey.Encrypted {
		if len(passphrase) == 0 {
			return fail("PROVENANCE_KEY_INVALID", "Private key is encrypted and requires a passphrase.")
		}
		if err := signingKey.Decrypt(passphrase); err != nil {
			return fail("PROVENANCE_SIGN_FAILED", "Could not decrypt OpenPGP private key with supplied passphrase.")
		}
	}

	// Build exact official Helm provenance message block: Chart.yaml YAML + "---\nfiles:\n  <name>: sha256:<hex>\n".
	metaBytes, err := yaml.Marshal(captured.Chart.Metadata)
	if err != nil {
		return fail("PROVENANCE_SIGN_FAILED", "Could not marshal chart metadata for provenance.")
	}
	sums := provenance.SumCollection{
		Files: map[string]string{
			req.ExpectedFileName: "sha256:" + captured.ArchiveSHA,
		},
	}
	sumBytes, err := yaml.Marshal(&sums)
	if err != nil {
		return fail("PROVENANCE_SIGN_FAILED", "Could not marshal checksums for provenance.")
	}
	var payload bytes.Buffer
	payload.Write(metaBytes)
	if !bytes.HasSuffix(metaBytes, []byte("\n")) {
		payload.WriteByte('\n')
	}
	payload.WriteString("...\n")
	payload.Write(sumBytes)

	cfg := &packet.Config{
		DefaultHash: crypto.SHA256,
		Time:        func() time.Time { return time.Now().UTC() },
	}
	var signed bytes.Buffer
	writer, err := clearsign.Encode(&signed, signingKey, cfg)
	if err != nil {
		return fail("PROVENANCE_SIGN_FAILED", "Could not initialize OpenPGP clearsign encoder.")
	}
	if _, err := writer.Write(payload.Bytes()); err != nil {
		_ = writer.Close()
		return fail("PROVENANCE_SIGN_FAILED", "Could not write provenance payload.")
	}
	if err := writer.Close(); err != nil {
		return fail("PROVENANCE_SIGN_FAILED", "Could not finalize OpenPGP signature.")
	}
	provBytes := signed.Bytes()

	// Independent post-sign self-verification against serialized public certificate!
	var pubBuf bytes.Buffer
	armW, err := armor.Encode(&pubBuf, openpgp.PublicKeyType, nil)
	if err != nil || entity.Serialize(armW) != nil || armW.Close() != nil {
		return fail("PROVENANCE_SIGN_FAILED", "Could not export public certificate for self-verification.")
	}
	pubRing, err := readKeyRing(pubBuf.Bytes())
	if err != nil {
		return fail("PROVENANCE_SIGN_FAILED", "Could not reload public certificate for self-verification.")
	}
	verified, vEnv := verifyProvenanceInternal(captured.ArchiveRaw, provBytes, req.ExpectedFileName, pubRing, req.ExpectedSignerFingerprint, cfg)
	if !vEnv.OK {
		return fail("PROVENANCE_SIGN_FAILED", "Generated provenance failed post-sign self-verification.")
	}

	return okEnvelope(signChartResult{
		FileName:           req.ExpectedFileName,
		ChartName:          captured.Chart.Name(),
		ChartVersion:       captured.Chart.Metadata.Version,
		ChartSHA256:        captured.ArchiveSHA,
		ProvenanceBase64:   provBytes,
		ProvenanceSHA256:   verified.ProvenanceSHA256,
		PrimaryFingerprint: verified.PrimaryFingerprint,
		SigningFingerprint: verified.SigningFingerprint,
	})
}

// selectSigningKey supports BOTH standard primary signing keys AND offline primary
// (GNU dummy primary / Certify-only primary) + active Signing (S) subkeys!
func selectSigningKey(ring openpgp.EntityList, expectedFP string, now time.Time) (*openpgp.Entity, *packet.PrivateKey, error) {
	want := strings.ToUpper(strings.TrimSpace(expectedFP))
	for _, entity := range ring {
		if entity == nil || entity.PrimaryKey == nil {
			continue
		}
		primaryFP := strings.ToUpper(hex.EncodeToString(entity.PrimaryKey.Fingerprint))
		// Check if entity is revoked.
		if entity.Revoked(now) {
			continue
		}
		// 1. Prefer active, non-dummy, sign-capable subkey if present and matching (or if primary is dummy / certify-only).
		var primarySign *packet.PrivateKey
		if entity.PrivateKey != nil && !entity.PrivateKey.Dummy() {
			if primaryCanSign(entity, now) {
				primarySign = entity.PrivateKey
			}
		}
		var subkeySign *packet.PrivateKey
		for _, sk := range entity.Subkeys {
			if sk.PrivateKey == nil || sk.PrivateKey.Dummy() || sk.PublicKey == nil || sk.Sig == nil {
				continue
			}
			if sk.Revoked(now) || isKeyExpired(sk.PublicKey, sk.Sig, now) {
				continue
			}
			// Require explicit FlagSign on subkeys so encryption/authentication subkeys
			// without KeyFlags are never selected for chart signing.
			if !sk.Sig.FlagSign {
				continue
			}
			skFP := strings.ToUpper(hex.EncodeToString(sk.PublicKey.Fingerprint))
			if want != "" && skFP == want {
				return entity, sk.PrivateKey, nil
			}
			if subkeySign == nil {
				subkeySign = sk.PrivateKey
			}
		}
		if want == "" || primaryFP == want {
			// If a signing subkey exists and primary is dummy or certify-only, use the signing subkey!
			if primarySign != nil {
				return entity, primarySign, nil
			}
			if subkeySign != nil {
				return entity, subkeySign, nil
			}
		}
	}
	return nil, nil, errors.New("no active sign-capable OpenPGP primary key or signing subkey found matching request")
}

func primaryCanSign(entity *openpgp.Entity, now time.Time) bool {
	if entity.PrimaryIdentity() == nil || entity.PrimaryIdentity().SelfSignature == nil {
		return true // minimalist test key without explicit key flags
	}
	sig := entity.PrimaryIdentity().SelfSignature
	if isKeyExpired(entity.PrimaryKey, sig, now) {
		return false
	}
	if !sig.FlagsValid {
		return true
	}
	return sig.FlagSign
}

func isKeyExpired(pub *packet.PublicKey, sig *packet.Signature, now time.Time) bool {
	if pub == nil || sig == nil {
		return false
	}
	if sig.SigExpired(now) {
		return true
	}
	if sig.KeyLifetimeSecs != nil && *sig.KeyLifetimeSecs > 0 {
		if now.After(pub.CreationTime.Add(time.Duration(*sig.KeyLifetimeSecs) * time.Second)) {
			return true
		}
	}
	return false
}

// zeroPrivateKey performs best-effort scrubbing of decrypted private key material
// from Go heap structs after signing (Go string request fields remain subject to GC).
func zeroPrivateKey(pk *packet.PrivateKey) {
	if pk == nil || pk.PrivateKey == nil {
		return
	}
	switch k := pk.PrivateKey.(type) {
	case *rsa.PrivateKey:
		if k.D != nil {
			clear(k.D.Bits())
		}
		for _, p := range k.Primes {
			if p != nil {
				clear(p.Bits())
			}
		}
	case *ecdsa.PrivateKey:
		if k.D != nil {
			clear(k.D.Bits())
		}
	case *ed25519.PrivateKey:
		clear(*k)
	case *pgpecdsa.PrivateKey:
		if k.D != nil {
			clear(k.D.Bits())
		}
	case *pgpeddsa.PrivateKey:
		clear(k.D)
	case *pgped25519.PrivateKey:
		clear(k.Key)
	case *pgped448.PrivateKey:
		clear(k.Key)
	}
}

func loadOptionalBytesOrFile(b64, filePath string, maxBytes int) ([]byte, error) {
	if b64 != "" && filePath != "" {
		return nil, errors.New("specify either inline base64 or file path, not both")
	}
	if b64 != "" {
		return decodeStrictBase64(b64, maxBytes)
	}
	if filePath != "" {
		return readLocalFileBounded(filePath, int64(maxBytes))
	}
	return nil, errors.New("missing required data or file path")
}
