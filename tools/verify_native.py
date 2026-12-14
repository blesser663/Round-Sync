"""Check split/universal rclone executables without executing target code."""
import argparse
import struct
from pathlib import Path
from zipfile import ZipFile

ARCH = {"armeabi-v7a": (1, 40), "arm64-v8a": (2, 183), "x86": (1, 3), "x86_64": (2, 62)}


def inspect_elf(stream, abi):
    header = stream.read(64)
    if header[:4] != b"\x7fELF" or header[5] != 1:
        raise ValueError(f"{abi}: expected little endian ELF")
    bits = header[4]
    kind, machine = struct.unpack_from("<HH", header, 16)
    if ARCH[abi] != (bits, machine) or kind != 3:
        raise ValueError(f"{abi}: wrong architecture or not PIE")
    wide = bits == 2
    start = struct.unpack_from("<Q" if wide else "<I", header, 32 if wide else 28)[0]
    size, count = struct.unpack_from("<HH", header, 54 if wide else 42)
    alignments = []
    executable = False
    for index in range(count):
        stream.seek(start + index * size)
        row = struct.unpack_from("<II6Q" if wide else "<8I", stream.read(size))
        if row[0] == 1:
            flags, offset, address = row[1:4] if wide else (row[6], row[1], row[2])
            executable |= bool(flags & 1)
            alignment = row[-1]
            if alignment < 4096 or alignment & (alignment - 1) or (offset - address) % alignment:
                raise ValueError(f"{abi}: invalid PT_LOAD")
            alignments.append(alignment)
    if not executable:
        raise ValueError(f"{abi}: missing executable segment")
    return min(alignments)


def verify(directory, strict):
    for split in [*ARCH, "universal"]:
        apk, = directory.glob(f"*-{split}-debug.apk")
        with ZipFile(apk) as package:
            libs = [name for name in package.namelist() if name.endswith("/librclone.so")]
            expected = ARCH if split == "universal" else [split]
            if sorted(libs) != sorted(f"lib/{abi}/librclone.so" for abi in expected):
                raise ValueError(f"{apk.name}: unexpected rclone entries {libs}")
            for abi in expected:
                with package.open(f"lib/{abi}/librclone.so") as stream:
                    alignment = inspect_elf(stream, abi)
                print(f"{apk.name}: {abi} minimum PT_LOAD alignment {alignment}")
                if alignment < 16384:
                    print(f"::warning::{abi} is not aligned for 16 KB pages")
                    if strict:
                        raise ValueError("16 KB alignment required")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("--require-16k", action="store_true")
    args = parser.parse_args()
    verify(args.directory, args.require_16k)
