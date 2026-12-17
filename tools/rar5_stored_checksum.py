#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Apply KodaHosting's stored-entry checksum correction to pinned libarchive 3.8.11."""
from pathlib import Path
import sys

file = Path(sys.argv[1]) / "libarchive/archive_read_support_format_rar5.c"
source = file.read_text()
# do_unstore_file advances last_unstore_ptr only. Use that counter when
# deciding if final verification is due and when reporting EOF.
start = source.index("static int rar5_read_data(struct archive_read *a, const void **buff,")
end = source.index("static int rar5_read_data_skip(", start)
original = source[start:end]
assert original.count("rar5->cstate.last_write_ptr") == 3
updated = original.replace("rar5->cstate.last_write_ptr", "(*output_position)")
updated = updated.replace("int ret;", """int ret;
	/* KodaHosting: stored entries have a separate output position. */
	const int64_t *output_position = (rar5->file.service || rar5->cstate.method == 0)
	    ? &rar5->cstate.last_unstore_ptr : &rar5->cstate.last_write_ptr;""", 1)
file.write_text(source[:start] + updated + source[end:])
