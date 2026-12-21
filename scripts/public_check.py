"""Inspect Git blobs directly. Never echo sensitive content, paths or matching lines."""
import hashlib
import os
import re
import subprocess
import sys
from pathlib import Path, PurePosixPath

def git(*args):
    return subprocess.check_output(["git", *args], stderr=subprocess.DEVNULL, env={**os.environ, "GIT_NO_REPLACE_OBJECTS":"1"})

BLOCKED = re.compile(r"(?i)(^|/)(\.env.*|\.lab|\.venv|\.storage|\.gitmodules|\.idea|\.gradle|\.kotlin|build|node_modules|local\.properties|google-services\.json|.*(?:credentials|secrets|signing.properties|id_rsa|id_ed25519).*)(/|$)|\.(?:p12|crt|cer|mobileconfig|hprof|pem|der|key|pfx|jks|keystore|log|db|sqlite|ovpn|har|apk|aab|jar|zip|png|jpg|mp4|heic)$")
RECOVERY_DATA = re.compile(
    r"(?i)(^|/)(?:\.HA_RESTORE[^/]*|kids_phone_restore|kids_phone_backup_hold|"
    r"kids_phone\.household[^/]*|backups|tmp_backups)(?:/|$)|\.(?:tar(?:\.[^/]*)?|tgz)$"
)
PATTERNS = {
    "workstation path": rb"/(?:Users|home)/[^/\s]+/|[A-Za-z]:\\Users\\",
    "private address": rb"\b(?:192\.168|10\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b",
    "private key": rb"-----BEGIN [A-Z ]*PRIVATE KEY-----",
    "service credential": rb"(?:gh[pousr]_|github_pat_|AKIA|xox[baprs]-|sk-[A-Za-z0-9_-]*|AIza)[a-zA-Z0-9_-]{16,}|eyJ[\w-]{12,}\.[\w-]{16,}\.[\w-]+",
    "embedded credential": rb"(?i)(?:token|password|api[_-]?key|secret|authorization|pin)\s*[\"']?\s*[:=]\s*[\"'][^\s\"']{6,}[\"']|https?://[^/\s]+:[^/\s]+@",
    "email": rb"[a-zA-Z0-9_.+-]+@(?!example\.(?:com|org|net)\b|users\.noreply\.github\.com)[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}",
    "phone": rb"\+[1-9]\d{9,14}\b",
}
def audit(path, body):
    # Only this reviewed, project-generated icon may bypass the binary ban.
    if path=="custom_components/kids_phone/brand/icon.png" and hashlib.sha256(body).hexdigest()=="6020bb0a18036ab6b3d157ab3c43305a51d8420b18589afa4208a757026da51f":
        return None
    if BLOCKED.search(path) or RECOVERY_DATA.search(path) or '..' in PurePosixPath(path).parts:
        return "forbidden filename"
    if len(body) > 1_000_000 or b'\0' in body:
        return "binary or oversized file"
    for name, pattern in PATTERNS.items():
        if re.search(pattern, body) or re.search(pattern, path.encode()):
            return name

def history(local, remote):
    if git("cat-file","-t",local).strip() != b"commit":
        sys.exit("Only commit refs supported. Review annotated tags separately.")
    revs=[local] if not remote.strip("0") else [remote+".."+local]
    for rev in git("rev-list",*revs).decode().splitlines():
        metadata = git("cat-file", "commit", rev)
        identities = re.findall(rb"^(?:author|committer) .* <([^>]+)> ", metadata.split(b"\n\n",1)[0],re.M)
        if len(identities)!=2 or not all(re.fullmatch(rb"[a-zA-Z0-9+_.-]+@users\.noreply\.github\.com", addr) for addr in identities):
            sys.exit("Use a GitHub noreply address for author and committer.")
        if audit("commit",metadata):
            sys.exit("Commit metadata failed privacy check.")
        check(rev)

def check(tree=None):
    rows = git("ls-tree","-rz",tree) if tree else git("ls-files","-sz")
    failed = False
    for index, row in enumerate(rows.rstrip(b"\0").split(b"\0")):
        if not row: continue
        meta,path = row.split(b"\t",1)
        mode,typ,sha = meta.split()
        oid = sha if tree else typ
        if mode not in (b'100644',b'100755'):
            issue = "unexpected file mode"
        else:
            issue = audit(path.decode(), git("cat-file","blob",oid.decode()))
        if issue:
            print(f"Blocked item {index+1}: {issue}. Inspect locally.")
            failed = True
    if failed: raise SystemExit(1)

if __name__ == "__main__":
    if "--message" in sys.argv:
        for name in ("GIT_AUTHOR_IDENT", "GIT_COMMITTER_IDENT"):
            identity=git("var",name)
            if not re.search(rb"<[a-zA-Z0-9+_.-]+@users\.noreply\.github\.com> ",identity) or audit("identity",identity):
                sys.exit("Configure your own GitHub noreply identity in this clone before committing.")
        if audit("message",Path(sys.argv[2]).read_bytes()):
            sys.exit("Commit message rejected by privacy check.")
    elif "--push" in sys.argv:
        for row in sys.stdin:
            src,local,dst,remote = row.split()
            if not local.strip("0"): continue
            if audit("branch",(src+" "+dst).encode()) or not dst.startswith(("refs/heads/","refs/tags/")):
                sys.exit("Ref rejected by privacy check.")
            history(local,remote)
    else:
        check()
    print("Public content checks passed")
