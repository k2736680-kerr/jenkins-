#!/usr/bin/env python3
"""Safely update declared KEY=VALUE entries in a target .env file from JSON secrets.

- Reads secrets JSON from --secrets-file <path> or '-' (stdin), never prints values.
- Updates existing KEY=... lines (matching optional leading whitespace / 'export ').
- Fails fast (leaving env file untouched) if any secret key is missing in env file.
- Backs up existing config file (0600) before replacement, preserving original mode and group (in-place when caller cannot chgrp).
"""
import argparse
import base64
import datetime
import json
import os
import re
import stat
import sys
import tempfile

KEY_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*$")
YAML_PATH_RE = re.compile(r"^[A-Za-z0-9_-]+(\.[A-Za-z0-9_-]+)*$")
SAFE_BARE_RE = re.compile(r"^[A-Za-z0-9_./:@%+=-]*$")
LINE_RE = re.compile(r"^([ \t]*(?:export[ \t]+)?)([A-Za-z_][A-Za-z0-9_]*)([ \t]*=).*$")
YAML_KV_RE = re.compile(r"^([ \t]*)([A-Za-z0-9_-]+):([ \t]*)(.*)$")
MAX_BACKUPS = 30


def fail(msg: str, code: int = 1) -> None:
    print(f"[secret-env][ERROR] {msg}", file=sys.stderr)
    sys.exit(code)


def format_env_value(key: str, val: str) -> str:
    if any(ch in val for ch in ("\n", "\r", "\x00")):
        fail(f"Secret value for {key} contains forbidden newline or NUL character")
    if SAFE_BARE_RE.match(val):
        return val
    if "'" not in val:
        return "'" + val + "'"
    # Value contains a single quote; double quotes work across Compose/dotenv when no '$'
    if "$" in val:
        fail(f"Secret value for {key} contains both single quote and '$'; unsupported in .env")
    escaped = (
        val.replace("\\", "\\\\")
        .replace('"', '\\"')
    )
    return '"' + escaped + '"'


def load_secrets(path: str, fmt: str = "json", file_type: str = "env") -> dict:
    key_re = YAML_PATH_RE if file_type == "yaml" else KEY_RE
    try:
        if fmt == "b64":
            if path == "-":
                raw = sys.stdin.read()
            else:
                with open(path, "r", encoding="utf-8") as f:
                    raw = f.read()
            data = {}
            for line in raw.splitlines():
                if not line:
                    continue
                if ":" not in line:
                    fail("Malformed b64 secrets line")
                k, v_b64 = line.split(":", 1)
                data[k] = base64.b64decode(v_b64.encode("ascii")).decode("utf-8")
        elif fmt == "kv0":
            if path == "-":
                raw_bytes = sys.stdin.buffer.read()
            else:
                with open(path, "rb") as f:
                    raw_bytes = f.read()
            if not raw_bytes:
                return {}
            parts = raw_bytes.split(b"\x00")
            if parts and parts[-1] == b"":
                parts.pop()
            if len(parts) % 2 != 0:
                fail("Malformed kv0 secrets stream (odd field count)")
            data = {}
            for i in range(0, len(parts), 2):
                k = parts[i].decode("utf-8")
                v = parts[i + 1].decode("utf-8")
                data[k] = v
        else:
            if path == "-":
                raw = sys.stdin.read()
            else:
                with open(path, "r", encoding="utf-8") as f:
                    raw = f.read()
            data = json.loads(raw)
    except SystemExit:
        raise
    except Exception as exc:
        fail(f"Failed to read secrets ({fmt}): {type(exc).__name__}")
    if not isinstance(data, dict):
        fail("Secrets payload must map key -> value")
    out = {}
    for k, v in data.items():
        if not isinstance(k, str) or not key_re.match(k):
            fail(f"Invalid secret key name: {k!r}")
        if not isinstance(v, str):
            fail(f"Secret value for {k} must be a string")
        out[k] = v
    return out


def format_yaml_value(key: str, val: str) -> str:
    if "\x00" in val or "\n" in val or "\r" in val:
        fail(f"Secret value for {key} contains forbidden newline or NUL character")
    return json.dumps(val, ensure_ascii=False)


def replace_yaml_lines(lines: list, secrets: dict) -> tuple:
    counts = {k: 0 for k in secrets}
    stack = []  # list of (indent_len, key_name)
    new_lines = []
    for line in lines:
        eol = ""
        body = line
        if body.endswith("\r\n"):
            eol = "\r\n"
            body = body[:-2]
        elif body.endswith("\n"):
            eol = "\n"
            body = body[:-1]
        stripped = body.lstrip(" \t")
        if not stripped or stripped.startswith("#") or stripped.startswith("- ") or stripped == "-":
            new_lines.append(line)
            continue
        m = YAML_KV_RE.match(body)
        if not m:
            new_lines.append(line)
            continue
        indent = len(m.group(1).expandtabs(2))
        key_name = m.group(2)
        rest = m.group(4)
        while stack and stack[-1][0] >= indent:
            stack.pop()
        path = ".".join([item[1] for item in stack] + [key_name])
        if path in secrets:
            counts[path] += 1
            sep = m.group(3) or " "
            rendered = format_yaml_value(path, secrets[path])
            new_lines.append(f"{m.group(1)}{key_name}:{sep}{rendered}{eol or chr(10)}")
        else:
            new_lines.append(line)
        # Only push as parent if it has no scalar value (nested mapping header)
        rest_no_comment = rest.split("#", 1)[0].strip() if not rest.lstrip().startswith(("'", '"')) else rest.strip()
        if rest_no_comment == "":
            stack.append((indent, key_name))
    return new_lines, counts


def backup_file(target_real: str, backup_dir: str, display_name: str) -> None:
    os.makedirs(backup_dir, mode=0o700, exist_ok=True)
    ts = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    dst = os.path.join(backup_dir, f"{display_name}.{ts}")
    fd = os.open(dst, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    try:
        with open(target_real, "rb") as src, os.fdopen(fd, "wb") as out:
            out.write(src.read())
    except Exception:
        try:
            os.unlink(dst)
        except OSError:
            pass
        raise
    prefix = f"{display_name}."
    entries = []
    for name in os.listdir(backup_dir):
        if name.startswith(prefix):
            full = os.path.join(backup_dir, name)
            if os.path.isfile(full):
                entries.append(full)
    entries.sort(key=lambda p: os.path.getmtime(p), reverse=True)
    for old in entries[MAX_BACKUPS:]:
        try:
            os.unlink(old)
        except OSError:
            pass


def main() -> None:
    parser = argparse.ArgumentParser(description="Inject secrets JSON into .env file")
    parser.add_argument("--env-file", required=True, help="Target .env file path")
    parser.add_argument("--secrets-file", required=True, help="Secrets file or '-' for stdin")
    parser.add_argument("--format", choices=("json", "kv0", "b64"), default="json", help="Input format (json, kv0, or b64 KEY:BASE64 lines)")
    parser.add_argument("--file-type", choices=("env", "yaml"), default="env", help="Target file type (env or yaml dotted paths)")
    parser.add_argument("--backup-dir", default="", help="Directory for backups")
    parser.add_argument("--no-backup", action="store_true", help="Skip backup creation")
    args = parser.parse_args()

    secrets = load_secrets(args.secrets_file, args.format, args.file_type)
    if not secrets:
        print("[secret-env] no secret keys provided, skip")
        return

    env_path = args.env_file
    if not os.path.exists(env_path):
        fail(f"Target config file does not exist: {env_path}")
    real_path = os.path.realpath(env_path)
    if not os.path.isfile(real_path):
        fail(f"Target config path is not a regular file: {env_path}")

    with open(real_path, "r", encoding="utf-8") as f:
        lines = f.read().splitlines(keepends=True)

    if args.file_type == "yaml":
        new_lines, counts = replace_yaml_lines(lines, secrets)
    else:
        counts = {k: 0 for k in secrets}
        new_lines = []
        for line in lines:
            eol = ""
            body = line
            if body.endswith("\r\n"):
                eol = "\r\n"
                body = body[:-2]
            elif body.endswith("\n"):
                eol = "\n"
                body = body[:-1]
            m = LINE_RE.match(body)
            if m and m.group(2) in secrets:
                key = m.group(2)
                counts[key] += 1
                rendered = format_env_value(key, secrets[key])
                new_lines.append(f"{m.group(1)}{key}{m.group(3)}{rendered}{eol or chr(10)}")
            else:
                new_lines.append(line)

    missing = sorted(k for k, c in counts.items() if c == 0)
    if missing:
        hint = "check YAML dotted paths" if args.file_type == "yaml" else "add KEY=${KEY} to .env first"
        fail(f"Key(s) not found in {env_path}: {', '.join(missing)} ({hint})")

    if not args.no_backup:
        backup_dir = args.backup_dir or os.path.join(os.path.dirname(os.path.abspath(env_path)), ".archive", "config")
        backup_file(real_path, backup_dir, os.path.basename(env_path))

    content = "".join(new_lines)
    if content and not content.endswith("\n"):
        content += "\n"

    st = os.stat(real_path)
    orig_mode = stat.S_IMODE(st.st_mode)
    orig_gid = st.st_gid

    target_dir = os.path.dirname(real_path) or "."
    tmp_fd, tmp_path = tempfile.mkstemp(prefix=".secret-env.", dir=target_dir)
    use_inplace = False
    try:
        if orig_gid != os.getegid():
            try:
                os.fchown(tmp_fd, -1, orig_gid)
            except PermissionError:
                use_inplace = True
        if use_inplace:
            os.close(tmp_fd)
            tmp_fd = -1
            os.unlink(tmp_path)
            tmp_path = ""
        else:
            os.fchmod(tmp_fd, orig_mode)
            with os.fdopen(tmp_fd, "w", encoding="utf-8") as out:
                tmp_fd = -1
                out.write(content)
                out.flush()
                os.fsync(out.fileno())
            os.chmod(tmp_path, orig_mode)
            os.replace(tmp_path, real_path)
            tmp_path = ""
    except Exception:
        if tmp_fd >= 0:
            try:
                os.close(tmp_fd)
            except OSError:
                pass
        if tmp_path:
            try:
                os.unlink(tmp_path)
            except OSError:
                pass
        raise

    if use_inplace:
        # Preserve original group/mode/inode when caller cannot chgrp a new temp file (e.g. deploy:101 0640)
        in_fd = os.open(real_path, os.O_WRONLY | os.O_TRUNC)
        with os.fdopen(in_fd, "w", encoding="utf-8") as out:
            out.write(content)
            out.flush()
            os.fsync(out.fileno())

    updated_keys = sorted(secrets.keys())
    print(f"[secret-env] updated {len(updated_keys)} key(s) in {env_path}: {', '.join(updated_keys)}")


if __name__ == "__main__":
    main()
