#!/usr/bin/env python3
"""Downloads Microsoft's Windows 10 Mobile emulator (build 15063) from Microsoft and takes flash.vhd out of it.

  sudo apt install cabextract msitools
  python3 get-image.py

Microsoft's licence terms apply to the files. Do not pass them on.
Already have the installer's files (EmulatorSetup.exe /layout)? Give the folder: python3 get-image.py FOLDER
"""
import hashlib, mmap, os, re, shutil, struct, subprocess, sys, tempfile, time, urllib.request
import xml.etree.ElementTree as ET
from urllib.parse import quote

SETUP = "https://download.microsoft.com/download/5/2/0/5209E834-4387-4AAA-B0BF-B45193795753/emulator/EmulatorSetup.exe"
OUT = "flash.vhd"


def stop(s):
    sys.exit("Error: " + s)


def sha1(path):
    h = hashlib.sha1()
    with open(path, "rb") as f:
        while b := f.read(1 << 20):
            h.update(b)
    return h.hexdigest().upper()


def fetch(url, to, digest=None):
    if digest and os.path.exists(to) and sha1(to) == digest:
        return
    for attempt in range(8):
        try:
            return download(url, to, digest)
        except OSError as e:            # timeouts and dropped connections
            if attempt == 7 or getattr(e, "code", 0) == 404 or getattr(e, "errno", 0) == 28:
                stop(f"{os.path.basename(to)}: {e}")
            print(f"\n  {e}; trying again")
            time.sleep(5)


def download(url, to, digest):
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, timeout=60) as r, open(to + ".part", "wb") as f:
        size, done = int(r.headers.get("Content-Length") or 0), 0
        while b := r.read(1 << 20):
            f.write(b)
            done += len(b)
            print(f"\r  {os.path.basename(to)}: {done >> 20} / {size >> 20} MB", end="", flush=True)
    print()
    if digest and sha1(to + ".part") != digest:
        stop(f"{os.path.basename(to)} arrived damaged. Run the script again.")
    os.replace(to + ".part", to)


def manifest(exe):
    """The list of files inside a WiX "burn" installer: a cabinet right after the program itself."""
    with open(exe, "rb") as f:
        data = f.read()
    pe = struct.unpack_from("<I", data, 0x3C)[0]
    if data[:2] != b"MZ" or data[pe:pe + 4] != b"PE\0\0":
        stop("this is not a Windows program: " + exe)
    count, optional = struct.unpack_from("<H", data, pe + 6)[0], struct.unpack_from("<H", data, pe + 20)[0]
    for i in range(count):
        s = pe + 24 + optional + 40 * i
        if data[s:s + 8] == b".wixburn":
            at = struct.unpack_from("<I", data, s + 20)[0]
            break
    else:
        stop("the installer has a different format than expected")
    stub, size = struct.unpack_from("<I", data, at + 24)[0], struct.unpack_from("<I", data, at + 48)[0]
    with tempfile.TemporaryDirectory() as t:
        with open(t + "/ux.cab", "wb") as f:
            f.write(data[stub:stub + size])
        subprocess.run(["cabextract", "-q", "-F", "0", "-d", t, t + "/ux.cab"], check=True)
        return ET.parse(t + "/0").getroot()


def payloads(root):
    """The parts of the emulator. Microsoft lists them without an address: they sit next to the installer."""
    for e in root.iter():
        if e.tag.rsplit("}", 1)[-1] == "Payload" and e.get("FilePath") and not e.get("DownloadUrl") and e.get("Packaging") != "embedded":
            path = e.get("FilePath").replace("\\", "/")
            yield path, SETUP.rsplit("/", 1)[0] + "/" + quote(path), (e.get("Hash") or "").upper(), int(e.get("FileSize") or 0)


def join(root, out):
    """Microsoft cut the disk into 100 MB pieces named tmpXXXX.tmp, and its installer glues them together.

    Names give the order. The disk's own block table proves it: every block must start with a row of 0xff
    exactly where the table says. Returns what went wrong, or None.
    """
    ps=[os.path.join(d,n) for d,_,ns in os.walk(root) for n in ns if re.fullmatch(r"tmp[0-9A-Fa-f]+\.tmp",n)]
    if not ps: return "no pieces of the disk found"
    ps.sort(key=lambda p:int(os.path.basename(p)[3:-4],16))
    m={}
    for p in ps:
        with open(p,"rb") as f: m[p]=mmap.mmap(f.fileno(),0,access=mmap.ACCESS_READ)
    big=max(len(x) for x in m.values())
    first=[p for p in ps if m[p][:8]==b"conectix"]
    last=[p for p in ps if m[p][-512:-504]==b"conectix"]
    if len(first)!=1 or len(last)!=1:
        return "unclear first or last piece: %d %d\n"%(len(first),len(last))+"\n".join("%s %d %r"%(os.path.basename(p),len(m[p]),m[p][:12]) for p in ps)
    a,z=first[0],last[0]
    tidy=ps[0]==a and ps[-1]==z
    i=ps.index(a); ps=ps[i:]+ps[:i]
    if z!=a: ps.remove(z); ps.append(z)
    if any(len(m[p])!=big for p in ps[:-1]): return "pieces of different sizes: "+str([len(m[p]) for p in ps])
    h=m[a]; at=struct.unpack(">Q",h[16:24])[0]
    if h[at:at+8]!=b"cxsparse": return "the disk header is unreadable"
    tab=struct.unpack(">Q",h[at+16:at+24])[0]; n,bs=struct.unpack(">II",h[at+28:at+36])
    if tab+4*n>big: return "the block table does not fit the first piece"
    marks=[[] for _ in ps]; total=big*(len(ps)-1)+len(m[ps[-1]])
    for e in struct.unpack(">%dI"%n,h[tab:tab+4*n]):
        if e!=0xffffffff:
            if e*512+bs>total: return "a piece is missing"
            k,o=divmod(e*512,big); marks[k].append(o)
    full=b"\xff"*512
    def score(p,k): return sum(m[p][o:o+512]==full for o in marks[k])
    good=lambda q: sum(score(p,k) for k,p in enumerate(q))
    want=sum(map(len,marks)); have=good(ps)
    if have<want*.9:
        mid=ps[1:-1]; q=[a]
        for k in range(1,len(ps)-1):
            b=max(mid,key=lambda p:score(p,k)); mid.remove(b); q.append(b)
        q+=[z] if len(ps)>1 else []
        if good(q)>have: ps,have=q,good(q)
    print(len(ps),"pieces, %d of %d blocks in place"%(have,want))
    if have<want*.9 and tidy: print("Note: the blocks do not prove the order; going by the names, which are consistent")
    elif have<want*.9: return "cannot find the order of the pieces: "+" ".join(os.path.basename(p) for p in ps)
    with open(out,"wb") as f:
        for i,p in enumerate(ps):
            with open(p,"rb") as r: shutil.copyfileobj(r,f,1<<20)
            print("\r  joining",i+1,"/",len(ps),end="",flush=True)
        f.flush(); os.fsync(f.fileno())
    print()
    return None if os.path.getsize(out)==total else "the joined disk is incomplete"


def unpack(folder):
    msis = [os.path.abspath(os.path.join(d, n)) for d, _, names in os.walk(folder) for n in names if n.lower().endswith(".msi")]
    with tempfile.TemporaryDirectory(dir=os.getcwd()) as t:
        for m in sorted(msis):
            subprocess.run(["msiextract", "-C", t, m], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, cwd=os.path.dirname(m))
        error = join(t, OUT)
        if error:
            stop(error)


def main():
    for tool in ("cabextract", "msiextract"):
        if not shutil.which(tool):
            stop(f"{tool} is missing. Run: sudo apt install cabextract msitools")
    if os.path.exists(OUT):
        stop(f"{OUT} is already here.")
    if len(sys.argv) > 1:
        folder = sys.argv[1]
    else:
        folder = "emulator-files"
        os.makedirs(folder, exist_ok=True)
        print("Getting the list of files from Microsoft")
        fetch(SETUP, folder + "/EmulatorSetup.exe")
        files = list(payloads(manifest(folder + "/EmulatorSetup.exe")))
        if not files:
            stop("the installer names no files to download")
        print(f"{len(files)} files, {sum(f[3] for f in files) >> 20} MB")
        for path, url, digest, _ in files:
            to = os.path.join(folder, *[p for p in path.split("/") if p not in ("", ".", "..")])
            os.makedirs(os.path.dirname(to), exist_ok=True)
            fetch(url, to, digest if len(digest) == 40 else None)
    print("Unpacking")
    unpack(folder)
    print(f"Done: {OUT}, {os.path.getsize(OUT) >> 20} MB. Copy it to the phone and pick it in tiledroid.")


if __name__ == "__main__":
    main()
