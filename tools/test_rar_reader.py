#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Run the actual Java writer and JNI reader with the upstream release's RAR fixtures."""
import binascii
import hashlib
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "eu.kodanetwork.mchost.util"
SOURCE = ROOT / "app/src/main/java" / PACKAGE.replace(".", "/")
BUILD = Path(sys.argv[1]).resolve()
FIXTURES = BUILD / "libarchive-3.8.11/libarchive/test"


def sample(key):
    path = FIXTURES / ("test_" + ("" if key.startswith("rar_multivolume") else "read_format_") + key + ".rar.uu")
    content = bytearray()
    lines = iter(path.read_bytes().splitlines())
    for line in lines:
        if line.startswith(b'begin '):
            break
    for line in lines:
        if line == b'end':
            break
        content.extend(binascii.a2b_uu(line))
    assert content[:4] == b"Rar!"
    return content


with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    (work / "Check.java").write_text("""
package eu.kodanetwork.mchost.util;
import java.io.IOException;
import java.io.File;
public class Check {
    public static void main(String[] args) throws Exception {
        File archive = new File(args[0]);
        try {
            RarExtract.extractBackup(archive, new File(args[1]));
            System.out.println("ok");
        } catch (RarExtract.Encrypted expected) {
            System.out.println("encrypted");
        } catch (IOException expected) {
            System.out.println("rejected");
        }
    }
}""")
    subprocess.run(["javac", "-d", work, SOURCE / "ArchiveStaging.java", SOURCE / "RarExtract.java",
                    work / "Check.java"], check=True)

    def verify(key, expected, data=None):
        archive = work / (key + ".rar")
        archive.write_bytes(sample(key) if data is None else data)
        output = work / key
        actual = subprocess.check_output(["java", "-Xcheck:jni", "-Djava.library.path=" + str(BUILD / "host"),
                                          "-cp", work, PACKAGE + ".Check", archive, output], text=True, timeout=15)
        assert actual.strip() == expected, (key, actual)
        return output

    for key, names, digest in [
        ("rar_binary_data", ["random_data.bin", "LibarchiveAddingTest.odt"],
         "632be20601e637dc42234ff8216e7197d28ce295c96e4394b539f5320dc453bb"),
        ("rar_windows", ["testdir/test.txt", "test.txt", "testshortcut.lnk"],
         "5556cb1b8b95b915328b0fe27fb54e974bc3bb88c50a19df0b65aa3b650e4843"),
        ("rar5_stored", ["helloworld.txt"],
         "fef9ad8cf601b43f76c6320075f62267c6e5c0a526d750a70b80c919a4a0aad8"),
        ("rar5_compressed", ["test.bin"],
         "588870a2dade35c2650fbb7898c9a9c7f21fce7c281198604e8d0c9737f2c375"),
        ("rar5_multiple_files_solid", [f"test{i}.bin" for i in range(1, 5)],
         "ce07c8afa89faf9109b21c5bfd64f1193737841d17818ab9c1f485e0fe2a518e")
    ]:
        out = verify(key, "ok")
        assert hashlib.sha256(b"".join((out / f).read_bytes() for f in names)).hexdigest() == digest, key
    for key in ("rar4_encrypted", "rar4_encrypted_filenames", "rar5_encrypted", "rar5_encrypted_filenames"):
        verify(key, "encrypted")
    for key in ("rar5_symlink", "rar5_hardlink", "rar_multivolume_single_file.part1"):
        verify(key, "rejected")
    data = sample("rar5_stored")
    verify("truncated", "rejected", data[:data.index(b"hello libarchive") + 5])
    data[data.index(b"hello libarchive")] ^= 1
    verify("crc", "rejected", data)
    verify("wrong_type", "rejected", b"not an archive")
    print("RAR reader passed 15 checks for contents, encryption, links, incomplete volumes and corruption")
