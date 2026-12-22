import ctypes
import hashlib
import io
import lzma
import os
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile
import zipfile

root = r"E:\dev\GitHub\tailremote"
out = os.path.join(root, "dist")
release_dir = os.path.join(os.environ["LOCALAPPDATA"], "TailRemoteBuild", "build-x64", "Release")
version = "2.4.0"
arch = "x64"
os.makedirs(out, exist_ok=True)

stage = tempfile.mkdtemp(prefix="TailRemote-stage-")
bundle = os.path.join(stage, "TailRemote")
os.makedirs(bundle)
try:
    for name in ("TailRemote.exe", "tailremote.com"):
        shutil.copy2(os.path.join(release_dir, name), os.path.join(bundle, name))
    shutil.copytree(os.path.join(release_dir, "Web"), os.path.join(bundle, "Web"))
    icon180 = os.path.join(bundle, "Web", "icon-180.png")
    if os.path.exists(icon180):
        os.remove(icon180)
    for doc in ("LICENSE", "THIRD_PARTY_LICENSES.md"):
        src = os.path.join(root, doc)
        if os.path.exists(src):
            shutil.copy2(src, os.path.join(bundle, doc))

    minify = os.path.join(root, "scripts", "minify-web.py")
    if os.path.exists(minify):
        subprocess.check_call([sys.executable, minify, os.path.join(bundle, "Web")])

    zip_path = os.path.join(out, f"TailRemote-{version}-windows-{arch}.zip")
    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for dp, _, fs in os.walk(bundle):
            for fn in sorted(fs):
                full = os.path.join(dp, fn)
                arc = os.path.relpath(full, stage).replace("\\", "/")
                z.write(full, arc)
    print("zip:", zip_path, os.path.getsize(zip_path))

    setup_src = os.path.join(release_dir, "TailRemote.Setup.exe")
    setup_path = os.path.join(out, f"TailRemote-{version}-windows-{arch}-setup.exe")
    shutil.copy2(setup_src, setup_path)

    files = []
    for dp, _, fs in os.walk(bundle):
        for fn in fs:
            full = os.path.join(dp, fn)
            arc = os.path.relpath(full, stage).replace("\\", "/")
            if len(arc.encode("utf-8")) >= 100:
                raise RuntimeError(f"Staged tar path exceeds ustar 99-byte limit: {arc!r}")
            ext = os.path.splitext(fn)[1].lower()
            is_pe = ext in (".exe", ".com", ".dll")
            files.append((0 if is_pe else 1, ext, arc, full))
    files.sort(key=lambda item: (item[0], item[1], item[2]))

    tar_buf = io.BytesIO()
    with tarfile.open(fileobj=tar_buf, mode="w", format=tarfile.USTAR_FORMAT) as tf:
        for _, _, arc, full in files:
            with open(full, "rb") as f:
                data = f.read()
            ti = tarfile.TarInfo(name=arc)
            ti.size = len(data)
            ti.mode = 0o644
            ti.uid = 0
            ti.gid = 0
            ti.uname = ""
            ti.gname = ""
            ti.mtime = 0
            tf.addfile(ti, io.BytesIO(data))
    raw = tar_buf.getvalue()
    if not raw or len(raw) > 128 * 1024 * 1024:
        raise RuntimeError("Invalid payload.tar size")
    raw_sha256 = hashlib.sha256(raw).hexdigest()
    lc, lp, pb = 3, 0, 1
    dict_size = 16 * 1024 * 1024
    filters = [
        {"id": lzma.FILTER_X86},
        {"id": lzma.FILTER_LZMA1, "preset": 9 | lzma.PRESET_EXTREME, "lc": lc, "lp": lp, "pb": pb, "dict_size": dict_size},
    ]
    comp = lzma.compress(raw, format=lzma.FORMAT_RAW, filters=filters)
    decomp = lzma.decompress(comp, format=lzma.FORMAT_RAW, filters=filters)
    if hashlib.sha256(decomp).hexdigest() != raw_sha256 or decomp != raw:
        raise RuntimeError("LZMA1+BCJ round-trip SHA-256 verification failed")
    prop = lc + lp * 9 + pb * 45
    payload = struct.pack("<4sBIQ", b"TRL1", prop, dict_size, len(raw)) + comp

    k32 = ctypes.WinDLL("kernel32", use_last_error=True)
    k32.BeginUpdateResourceW.argtypes = [ctypes.c_wchar_p, ctypes.c_bool]
    k32.BeginUpdateResourceW.restype = ctypes.c_void_p
    k32.UpdateResourceW.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_void_p, ctypes.c_ushort, ctypes.c_void_p, ctypes.c_uint]
    k32.UpdateResourceW.restype = ctypes.c_bool
    k32.EndUpdateResourceW.argtypes = [ctypes.c_void_p, ctypes.c_bool]
    k32.EndUpdateResourceW.restype = ctypes.c_bool

    h = k32.BeginUpdateResourceW(setup_path, False)
    if not h:
        raise RuntimeError(f"BeginUpdateResourceW failed: {ctypes.get_last_error()}")
    buf = ctypes.create_string_buffer(payload)
    if not k32.UpdateResourceW(h, ctypes.c_void_p(10), ctypes.c_void_p(201), 0, buf, len(payload)):
        err = ctypes.get_last_error()
        k32.EndUpdateResourceW(h, True)
        raise RuntimeError(f"UpdateResourceW failed: {err}")
    if not k32.EndUpdateResourceW(h, False):
        raise RuntimeError(f"EndUpdateResourceW failed: {ctypes.get_last_error()}")
    print("setup:", setup_path, os.path.getsize(setup_path))
finally:
    shutil.rmtree(stage, ignore_errors=True)