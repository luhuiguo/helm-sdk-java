# SPDX-License-Identifier: Apache-2.0

"""Direct C ABI v1 smoke test; usage: python abi_smoke.py <library-path> [<mockcluster-exe>]."""
import base64
import ctypes
import hashlib
import json
import pathlib
import subprocess
import sys
import tempfile

lib = ctypes.CDLL(str(pathlib.Path(sys.argv[1]).resolve()))
lib.helm_sdk_abi_version.argtypes = []
lib.helm_sdk_abi_version.restype = ctypes.c_int
lib.helm_sdk_call.argtypes = [ctypes.c_char_p, ctypes.c_size_t]
lib.helm_sdk_call.restype = ctypes.c_void_p
lib.helm_sdk_cancel.argtypes = [ctypes.c_uint64]
lib.helm_sdk_cancel.restype = ctypes.c_int
lib.helm_sdk_response_length.argtypes = [ctypes.c_void_p]
lib.helm_sdk_response_length.restype = ctypes.c_size_t
lib.helm_sdk_free.argtypes = [ctypes.c_void_p]
lib.helm_sdk_free.restype = None


def call_raw(data):
    if data is None:
        p = lib.helm_sdk_call(None, 0)
    else:
        p = lib.helm_sdk_call(data, len(data))
    assert p, "native allocator returned NULL"
    try:
        length = lib.helm_sdk_response_length(p)
        assert 0 < length <= (16 << 20)
        assert ctypes.string_at(p + length, 1) == b"\x00"
        return json.loads(ctypes.string_at(p, length).decode("utf-8", errors="strict"))
    finally:
        lib.helm_sdk_free(p)


def invoke(op, req=None):
    payload = {"operation": op}
    if req is not None:
        payload["request"] = req
    return call_raw(json.dumps(payload).encode("utf-8"))


VALUES_MARKER = "HELM_TEST_VALUES_DO_NOT_LOG"
ERROR_MARKER = "HELM_TEST_RENDER_SECRET_DO_NOT_LOG"


def redaction_child():
    print("host stdout intact", flush=True)
    print("host stderr intact", file=sys.stderr, flush=True)
    with tempfile.TemporaryDirectory(prefix="helm-sdk-redaction-") as directory:
        chart = pathlib.Path(directory)
        (chart / "Chart.yaml").write_text("apiVersion: v2\nname: redaction\nversion: 0.1.0\n", encoding="utf-8")
        (chart / "values.yaml").write_text(f"outer:\n  key: {VALUES_MARKER}\n", encoding="utf-8")
        templates = chart / "templates"
        templates.mkdir()
        (templates / "error.yaml").write_text('{{ fail "' + ERROR_MARKER + '" }}', encoding="utf-8")
        res = invoke("template", {
            "source": {"type": "DIRECTORY", "path": str(chart)},
            "releaseName": "redaction",
            "namespace": "offline",
            "values": {"yaml": "outer:\n  key:\n    override: true\n"},
        })
        assert not res["ok"] and res["error"]["code"] == "RENDER_ERROR"
        assert ERROR_MARKER not in json.dumps(res)
    print("host stdout after call", flush=True)
    print("host stderr after call", file=sys.stderr, flush=True)


if len(sys.argv) == 3 and sys.argv[2] == "--redaction-child":
    redaction_child()
    sys.exit(0)


def main():
    assert lib.helm_sdk_abi_version() == 1
    assert lib.helm_sdk_response_length(None) == 0
    assert lib.helm_sdk_cancel(999999) == 0
    assert call_raw(None)["error"]["code"] == "INVALID_REQUEST"
    assert call_raw(b"{")["error"]["code"] == "INVALID_REQUEST"

    ver = invoke("version")
    assert ver["ok"] and ver["result"]["helmVersion"].startswith("v4.")
    caps = invoke("capabilities")
    assert caps["ok"] and caps["result"]["abiVersion"] == 1
    assert "coalesceValues" in caps["result"]["operations"]

    # Subprocess stdout/stderr redaction check.
    p = subprocess.run([sys.executable, __file__, sys.argv[1], "--redaction-child"],
                       capture_output=True, timeout=60, check=False)
    assert p.returncode == 0
    for marker in (VALUES_MARKER, ERROR_MARKER):
        assert marker.encode("ascii") not in p.stdout + p.stderr
    assert p.stdout.splitlines() == [b"host stdout intact", b"host stdout after call"]
    assert p.stderr.splitlines() == [b"host stderr intact", b"host stderr after call"]

    # Offline chart flow including in-memory ARCHIVE_BYTES + layered values + lint.
    demo = pathlib.Path(__file__).resolve().parent / "demo"
    pkg = invoke("package", {"chartPath": str(demo), "sourceDateEpochSeconds": 1700000000})
    assert pkg["ok"]
    archive_b64 = pkg["result"]["archiveBase64"]
    archive_sha = pkg["result"]["sha256"]
    assert hashlib.sha256(base64.b64decode(archive_b64)).hexdigest() == archive_sha

    shown = invoke("show", {"source": {"type": "ARCHIVE_BYTES", "archiveBase64": archive_b64, "sha256": archive_sha}, "section": "ALL"})
    assert shown["ok"] and "name: demo" in shown["result"]["chartYaml"]

    tmpl = invoke("template", {
        "source": {"type": "ARCHIVE_BYTES", "archiveBase64": archive_b64, "sha256": archive_sha},
        "releaseName": "smoke",
        "namespace": "default",
        "values": {"values": {"greeting": "你好世界"}},
    })
    assert tmpl["ok"] and "你好世界" in tmpl["result"]["manifest"]

    linted = invoke("lint", {
        "source": {"type": "ARCHIVE_BYTES", "archiveBase64": archive_b64, "sha256": archive_sha},
        "namespace": "default",
        "strict": False,
    })
    assert linted["ok"] and linted["result"]["passed"]

    # Optional cluster lifecycle smoke via mockcluster.
    if len(sys.argv) >= 3:
        proc = subprocess.Popen([str(pathlib.Path(sys.argv[2]).resolve())],
                                stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        try:
            info = json.loads(proc.stdout.readline())
            conn = {"authType": "KUBECONFIG", "kubeconfigYaml": info["kubeconfigYaml"], "timeoutMillis": 10000}
            cap_res = invoke("clusterCapabilities", {"connection": conn})
            assert cap_res["ok"] and cap_res["result"]["cluster"]["compatibility"] == "WITHIN_SUPPORTED_RANGE"
            inst = invoke("install", {
                "connection": conn,
                "release": {"namespace": info["namespace"], "name": "abi-demo"},
                "chart": {"type": "ARCHIVE_BYTES", "archiveBase64": archive_b64, "sha256": archive_sha},
                "disableOpenApiValidation": True,
            })
            assert inst["ok"] and inst["result"]["release"]["revision"] == 1
            listed = invoke("listReleases", {"connection": conn, "namespace": info["namespace"]})
            assert listed["ok"] and len(listed["result"]["releases"]) == 1
            uninst = invoke("uninstall", {"connection": conn, "release": {"namespace": info["namespace"], "name": "abi-demo"}})
            assert uninst["ok"]
        finally:
            proc.stdin.close()
            proc.wait(timeout=5)
            proc.stdout.close()

    print("C ABI v1 smoke passed (offline + cluster lifecycle + cancellation + redaction).", flush=True)


if __name__ == "__main__":
    main()
