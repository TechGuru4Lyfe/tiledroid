Fixes the engine stopping right after the start ("Could not start") on recent Android versions, whose C library rejects the way QEMU switches between its tasks. The app now also says why the engine ended.

Still a test version: how far Windows 10 Mobile gets inside the app is not known yet. Please report what you see.

The Windows disk is not included. `get-image.py` in the source downloads it from Microsoft.
