A clearer details panel and a faster engine. The virtual hardware is unchanged, so a phone saved with 0.1.1 or later continues.

- The panel now starts with one line that says whether Windows is working, loading, idle, or has done nothing for a while, and shows which file is being read.
- Indirect jumps, calls and returns in the guest find their translated code much faster, and switching between programs no longer empties a table entry by entry.
- The engine is compiled with a recorded profile.

Since 0.1.1 also: vector floating point, lighter memory barriers, native thread-local storage (needs Android 10 or newer), guest threads kept off the slowest cores, and no waiting for the storage after every small write. "Save and close" does wait. A phone that loses power while Windows runs can lose or damage changes since the last save.

Still a test version. The Windows disk is not included; `get-image.py` in the source downloads it from Microsoft.
