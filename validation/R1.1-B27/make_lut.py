"""Regenerate the packed copy of RAWR NTRL used by the app."""
from pathlib import Path
import hashlib, struct
directory = Path(__file__).resolve().parent
raw = (directory / "rawr_ntrl.cube").read_bytes()
assert hashlib.sha256(raw).hexdigest() == "c734c27e1a3c939f7776af12b483968769b9e9414e3e0a527c404d4142ed2333"
values = list(map(float, b" ".join(raw.splitlines()[5:]).split()))
assert len(values) == 33**3 * 3
(directory.parent.parent / "app/resources/lux/ntrl.bin").write_bytes(struct.pack("<%df" % len(values), *values))
