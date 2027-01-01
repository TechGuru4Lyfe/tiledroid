First native work, and a record of what to speed up next. The virtual hardware is unchanged, so a phone saved with 0.1.1 or later continues.

- When Windows copies or fills memory with the processor's repeat instructions, the phone's processor now does it directly, a page at a time, instead of one translated step per element. In an emulated ARM test on a PC, copying 4 KB blocks was about 12 times faster, and byte by byte about 30 times. How much of that is felt in Windows is not known yet.
- "Copy details" now lists where in Windows' files the time goes.

Windows itself is x86 code and is still translated; it does not run natively.

Still a test version. The Windows disk is not included; `get-image.py` in the source downloads it from Microsoft.
