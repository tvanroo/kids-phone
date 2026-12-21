"""Exercise real atomic storage on disposable Home Assistant subprocesses."""
import asyncio
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from unittest.mock import patch

from atomicwrites import AtomicWriter

import live_home


async def interrupt(root, after):
    async with live_home.instance(root) as (_, call, *_):
        reviews = json.loads(await asyncio.to_thread((root / ".reviews").read_text))
        state = await call("read")
        for name, args in reviews.items():
            rule = state["children"][name]["switchRule"]
            assert rule["state"] == "pending" and rule["reviewId"] == args["reviewId"]
            assert state["revision"] == args["expectedRevision"]
            assert state["children"][name]["profile"] == "Young Kids"
        assert not any(e["operation"] == "switch_apply" for e in state["events"])
        if after:
            print("PASS interrupted before replacement retained both pending reviews", flush=True)

        original = AtomicWriter.commit

        def interrupted_commit(writer, stream):
            if Path(writer._path) != root / ".storage" / "kids_phone.household":
                return original(writer, stream)
            if after:
                original(writer, stream)
            # Terminate this test server without shutdown callbacks or a WebSocket reply.
            os._exit(82 if after else 81)

        with patch.object(AtomicWriter, "commit", interrupted_commit):
            await call("switch_approve", **reviews["Test"])
        raise AssertionError("The household write did not reach the interruption point")


def rehearse():
    with tempfile.TemporaryDirectory() as folder:
        root = Path(folder).resolve()
        server = [sys.executable, live_home.__file__, str(root)]
        for phase in ("setup", "restart"):
            subprocess.run([*server, phase], check=True, timeout=90)
        for phase, expected in (("before", 81), ("after", 82)):
            result = subprocess.run([sys.executable, __file__, phase], cwd=root, timeout=90)
            assert result.returncode == expected
        (root / ".winner").write_text("Test")
        subprocess.run([*server, "verify"], check=True, timeout=90)
        print("PASS interrupted after replacement retained only the committed switch")


if __name__ == "__main__":
    if len(sys.argv) == 1:
        rehearse()
    elif sys.argv[1:] in (["before"], ["after"]) and Path(".kids-phone-test").is_file() and Path(".reviews").is_file():
        asyncio.run(interrupt(Path.cwd(), sys.argv[1] == "after"))
    else:
        raise ValueError("Run without arguments")
