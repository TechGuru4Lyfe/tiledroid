A details panel that shows what Windows is running and how long each step takes, and a faster engine. The virtual hardware is unchanged, so a phone saved with 0.1.1 continues.

- Thread-local data uses Android's own mechanism instead of a slow stand-in. Needs Android 10 or newer.
- Lighter memory barriers between the guest's processor cores.
- Packed floating point (used for drawing) runs on the phone's vector unit.
- The guest's processor threads avoid the slowest cores.
- The disk no longer waits for the storage after every small write. "Save and close" does. A phone that loses power while Windows runs can lose or damage changes since the last save.

Still a test version. The Windows disk is not included; `get-image.py` in the source downloads it from Microsoft.
