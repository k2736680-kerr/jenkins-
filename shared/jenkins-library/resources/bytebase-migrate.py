import base64
import hashlib
import json
import os
from pathlib import Path
import re
import tarfile
import sys
import time
import urllib.error
import urllib.request
import uuid

MANIFEST = Path(".bytebase-migrations.json")
CUTOVER = Path(".bytebase-cutover.json")
# 迁移文件一律 bytebase/migrations/<14位时间戳>_xxx.sql；目标一律仓库 bytebase/targets.json。

def pack(app):
    pattern = r"bytebase/migrations/(\d{14})_[^/]+\.sql"
    prefix = "bytebase/migrations/"
    files = {}
    targets = {}
    laravel = set()
    with tarfile.open(".bytebase-source.tar") as source:
        for member in source:
            path = member.name
            if path.startswith("database/migrations/") and path.endswith(".php"):
                if not member.isfile() or Path(path).parent.as_posix() != "database/migrations":
                    raise RuntimeError("Invalid Laravel migration path: " + path)
                laravel.add(Path(path).stem)
            if path == "bytebase/targets.json":
                if not member.isfile():
                    raise RuntimeError("Bytebase target declaration must be a regular file")
                targets = json.load(source.extractfile(member))
            if not path.startswith(prefix) or not path.endswith(".sql"):
                continue
            match = re.fullmatch(pattern, path)
            if not match or not member.isfile():
                raise RuntimeError("Invalid migration file: " + path)
            version = int(match[1])
            content = source.extractfile(member).read()
            if version in files or not content.strip():
                raise RuntimeError("Duplicate version or empty SQL: " + path)
            files[version] = {"path": path, "version": str(version).zfill(20), "statement": base64.b64encode(content).decode()}
    MANIFEST.write_text(json.dumps({"targets": targets, "app": app, "commit": os.environ["BB_COMMIT"],
                                   "laravel": sorted(laravel), "files": [files[v] for v in sorted(files)]}))

def check_laravel(manifest, cutover):
    files = {file["path"] for file in manifest["files"]}
    historical = set(cutover.get("applied") or [])
    for name in sorted(set(manifest["laravel"]) - historical):
        version = re.fullmatch(r"(\d{4})_(\d{2})_(\d{2})_(\d{6})_(.+)", name)
        if not version:
            raise RuntimeError("Invalid Laravel migration filename: " + name)
        stamp = "".join(version.groups()[:4])
        expected = f"bytebase/migrations/{stamp}_{version[5]}.sql"
        if expected not in files:
            raise RuntimeError(f"Laravel migration {name} requires reviewed SQL at {expected}")
    for file in manifest["files"]:
        stamp = Path(file["path"]).name.split("_", 1)[0]
        if len(stamp) != 14 or not stamp.isdigit():
            raise RuntimeError("Bytebase SQL 文件名必须是 14 位时间戳： " + file["path"])

def resolve_target(app, track, manifest):
    """target 的唯一来源：仓库 bytebase/targets.json。"""
    target = (manifest.get("targets") or {}).get(track)
    if not target:
        raise RuntimeError(f"{app}/{track} 缺少 Bytebase target：请在该仓库加 bytebase/targets.json")
    if not re.fullmatch(r"instances/[^/]+/databases/[^/]+", target):
        raise RuntimeError("Invalid Bytebase target: " + target)
    return target

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None

def run(app, track):
    manifest = json.loads(MANIFEST.read_text())
    if manifest["app"] != app:
        raise RuntimeError("Migration artifacts do not match the current app")
    files = manifest["files"]
    cutover = json.loads(CUTOVER.read_text()).get(app, {}).get(track) or {}
    target = resolve_target(app, track, manifest)

    if not files:
        print("Bytebase: no migration SQL in the published commit.")
        return
    floor = cutover.get("floor")
    if floor is None:
        raise RuntimeError(f"{app}/{track} 缺少基线 floor：请在 resources/bytebase-cutover.json 里补")
    files = [f for f in files if int(f["version"]) > int(floor)]
    if not files:
        print(f"Bytebase: no SQL newer than floor {floor}.")
        return
    check_laravel(manifest, cutover)

    opener = urllib.request.build_opener(NoRedirect)
    token = None

    def call(method, body):
        headers = {"Content-Type": "application/json", "Connect-Protocol-Version": "1"}
        if token:
            headers["Authorization"] = "Bearer " + token
        request = urllib.request.Request("https://bytebase.moyoung.com/bytebase.v1." + method,
                                         json.dumps(body).encode(), headers)
        try:
            with opener.open(request, timeout=20) as response:
                return json.load(response)
        except urllib.error.HTTPError as error:
            raise RuntimeError(f"Bytebase {method}: HTTP {error.code}") from None

    token = call("AuthService/Login", {"email": os.environ["BB_USER"], "password": os.environ["BB_KEY"]})["token"]
    info = call("DatabaseService/GetDatabase", {"name": target})
    project = info["project"]
    if not project.startswith("projects/"):
        raise RuntimeError(f"Unexpected Bytebase project for {target}: {project}")
    if info.get("effectiveEnvironment", info.get("environment")) != "environments/" + track:
        raise RuntimeError(f"Unexpected Bytebase environment for {target}")
    digest = hashlib.sha256(json.dumps([target, files], sort_keys=True).encode()).hexdigest()[:24]
    title = f"Jenkins migration {app} {track} {digest}"
    parent = {"parent": project, "pageSize": 100}
    while True:
        page = call("PlanService/ListPlans", parent)
        plan = next((p for p in page.get("plans", []) if p.get("title") == title), None)
        if plan or not page.get("nextPageToken"):
            break
        parent["pageToken"] = page["nextPageToken"]
    if not plan:
        release = call("ReleaseService/CreateRelease", {"parent": project, "release": {"type":"VERSIONED", "files": files}})
        plan = call("PlanService/CreatePlan", {"parent": project, "plan": {
            "title": title, "description": f"Commit {manifest['commit']}",
            "specs": [{"id":str(uuid.uuid4()), "changeDatabaseConfig": {"targets":[target], "release": release["name"]}}]
        }})
    spec, = plan["specs"]
    if spec["changeDatabaseConfig"]["targets"] != [target]:
        raise RuntimeError("Existing migration plan has a different target")
    name = plan["name"] + "/rollout"
    plan_url = f"https://bytebase.moyoung.com/{plan['name']}"
    print(f"Bytebase: {plan['name']} for {target} ({plan_url})", flush=True)
    preview_lines = [
        f"Bytebase Target: {target}",
        f"Bytebase Plan: {plan_url}",
        f"Files ({len(files)}):",
    ]
    for f in files:
        sql_text = base64.b64decode(f["statement"]).decode("utf-8", errors="replace").strip()
        preview_lines.append(f"\n-- {f['path']} --\n{sql_text}")
    Path(".bytebase-preview.txt").write_text("\n".join(preview_lines) + "\n", encoding="utf-8")
    Path(".bytebase-summary.json").write_text(json.dumps({
        "count": len(files),
        "files": [Path(f["path"]).name for f in files],
        "planUrl": plan_url,
    }), encoding="utf-8")
    rollout = (call("RolloutService/GetRollout", {"name": name}) if plan.get("hasRollout")
               else call("RolloutService/CreateRollout", {"parent": plan["name"], "target": "environments/" + track}))
    stage, = rollout["stages"]
    task, = stage["tasks"]
    if stage["environment"] != "environments/" + track:
        raise RuntimeError("Unexpected rollout environment")
    if task.get("status") == "NOT_STARTED":
        call("RolloutService/BatchRunTasks", {"parent":stage["name"],"tasks":[task["name"]]})
    deadline = time.monotonic() + 900
    while time.monotonic() < deadline:
        current = call("RolloutService/GetRollout", {"name": name})["stages"][0]["tasks"][0]
        status = current.get("status")
        if status == "DONE":
            print("Bytebase: migration succeeded.", flush=True)
            return
        if status in ("FAILED", "CANCELED", "SKIPPED"):
            raise RuntimeError(f"Bytebase task {current['name']} ended with {status}")
        time.sleep(4)
    raise RuntimeError(f"Bytebase migration is still pending: {name}")

if __name__ == "__main__":
    if sys.argv[1] == "pack":
        pack(sys.argv[2])
    else:
        sys.exit(run(sys.argv[2], sys.argv[3]) or 0)
