import contextlib
import io
import struct
import sys
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parent))

import verify_native  # noqa: E402


def make_elf(bits, machine, alignment=0x4000, kind=3, executable=True, offset=0, address=0):
    wide = bits == 2
    header_size = 64 if wide else 52
    program_header_size = 56 if wide else 32
    header = bytearray(header_size)
    header[:4] = b"\x7fELF"
    header[4] = bits
    header[5] = 1
    struct.pack_into("<HH", header, 16, kind, machine)
    phoff = header_size
    if wide:
        struct.pack_into("<Q", header, 32, phoff)
    else:
        struct.pack_into("<I", header, 28, phoff)
    if wide:
        struct.pack_into("<HH", header, 54, program_header_size, 1)
    else:
        struct.pack_into("<HH", header, 42, program_header_size, 1)
    flags = 1 if executable else 4
    if wide:
        row = struct.pack("<II6Q", 1, flags, offset, address, address, 0, 0, alignment)
    else:
        row = struct.pack("<8I", 1, offset, address, address, 0, 0, flags, alignment)
    return bytes(header) + row


class VerifyNativeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)

    def populate_valid(self, alignment=0x4000):
        for split, (bits, machine) in verify_native.ARCH.items():
            path = self.dir / f"roundsync_v1.0-{split}-debug.apk"
            with ZipFile(path, "w") as package:
                package.writestr(
                    f"lib/{split}/librclone.so",
                    make_elf(bits, machine, alignment=alignment),
                )
        universal = self.dir / "roundsync_v1.0-universal-debug.apk"
        with ZipFile(universal, "w") as package:
            for abi, (bits, machine) in verify_native.ARCH.items():
                package.writestr(
                    f"lib/{abi}/librclone.so",
                    make_elf(bits, machine, alignment=alignment),
                )

    def test_accepts_strict_16k_packaging(self):
        self.populate_valid()
        verify_native.verify(self.dir, strict=True)

    def test_strict_rejects_misaligned_native_library(self):
        self.populate_valid(alignment=0x1000)
        with self.assertRaisesRegex(ValueError, "16 KB alignment required"):
            verify_native.verify(self.dir, strict=True)

    def test_non_strict_warns_but_accepts_misaligned_library(self):
        self.populate_valid(alignment=0x1000)
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            verify_native.verify(self.dir, strict=False)
        self.assertIn("::warning::", output.getvalue())

    def test_rejects_extra_native_entry_in_split(self):
        self.populate_valid()
        split = self.dir / "roundsync_v1.0-x86_64-debug.apk"
        with ZipFile(split, "w") as package:
            package.writestr("lib/x86_64/librclone.so", make_elf(2, 62))
            package.writestr("lib/x86/librclone.so", make_elf(1, 3))
        with self.assertRaisesRegex(ValueError, "unexpected rclone entries"):
            verify_native.verify(self.dir, strict=True)

    def test_rejects_non_pie_binary(self):
        self.populate_valid()
        split = self.dir / "roundsync_v1.0-x86-debug.apk"
        with ZipFile(split, "w") as package:
            package.writestr("lib/x86/librclone.so", make_elf(1, 3, kind=2))
        with self.assertRaisesRegex(ValueError, "not PIE"):
            verify_native.verify(self.dir, strict=True)

    def test_rejects_binary_without_executable_segment(self):
        self.populate_valid()
        split = self.dir / "roundsync_v1.0-x86_64-debug.apk"
        with ZipFile(split, "w") as package:
            package.writestr("lib/x86_64/librclone.so", make_elf(2, 62, executable=False))
        with self.assertRaisesRegex(ValueError, "missing executable segment"):
            verify_native.verify(self.dir, strict=True)

    def test_rejects_unordered_load_alignment_relation(self):
        self.populate_valid()
        split = self.dir / "roundsync_v1.0-x86_64-debug.apk"
        with ZipFile(split, "w") as package:
            package.writestr("lib/x86_64/librclone.so", make_elf(2, 62, address=0x1000))
        with self.assertRaisesRegex(ValueError, "invalid PT_LOAD"):
            verify_native.verify(self.dir, strict=True)


if __name__ == "__main__":
    unittest.main()
