#!/usr/bin/env python3
"""个人定制版发版脚本：版本单一来源 + 自建 releases 服务上传登记。

版本号只在 gradle.properties 的 personalVersionName 写一次，Android/Windows 构建参数、
发布 tag、APK/ZIP 文件名全部由这里推导，versionCode 与 release.yml 保持同一公式：
    (major * 10000 + minor * 100 + patch) * 100 + 99

用法：
    python3 scripts/personal_release.py version
    python3 scripts/personal_release.py publish --android <apk> --windows <zip>
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GRADLE_PROPERTIES = ROOT / "gradle.properties"
RELEASE_BASE = os.environ.get("RELEASE_BASE", "https://dash.ranlewis.us.ci/api/releases")
RELEASE_APP = os.environ.get("RELEASE_APP", "melodia")
OIDC_AUDIENCE = os.environ.get("OIDC_AUDIENCE", "dash.ranlewis.us.ci")
USER_AGENT = "melodia-personal-release/1.0"


class PublishError(RuntimeError):
    pass


def read_version() -> tuple[str, int]:
    text = GRADLE_PROPERTIES.read_text(encoding="utf-8")
    match = re.search(r"^\s*personalVersionName\s*=\s*(\d+\.\d+\.\d+)\s*$", text, re.M)
    if not match:
        raise PublishError(f"gradle.properties 缺少 personalVersionName=x.y.z")
    version = match.group(1)
    major, minor, patch = (int(part) for part in version.split("."))
    return version, (major * 10000 + minor * 100 + patch) * 100 + 99


def request_json(method: str, url: str, body: dict | None = None, bearer: str | None = None,
                 attempts: int = 3) -> dict:
    """JSON API 调用；失败时把 HTTP 状态与后端响应体带进异常（不含凭据）。"""
    data = json.dumps(body).encode("utf-8") if body is not None else None
    headers = {"User-Agent": USER_AGENT}
    if bearer:
        headers["Authorization"] = f"Bearer {bearer}"
    if data is not None:
        headers["Content-Type"] = "application/json"
    safe_url = url.split("?", 1)[0]
    last = ""
    for attempt in range(1, attempts + 1):
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                payload = json.loads(resp.read().decode("utf-8"))
                # 后端统一响应包 {code, data, message}，业务字段在 data 下
                return payload["data"] if isinstance(payload, dict) and "data" in payload and "code" in payload else payload
        except urllib.error.HTTPError as exc:
            detail = exc.read().decode("utf-8", "replace").strip()[:400]
            # 4xx 是确定性的业务错误，重试无意义；5xx 可能是 JWKS 上游抖动
            if 400 <= exc.code < 500:
                raise PublishError(f"{method} {safe_url} -> HTTP {exc.code}: {detail}") from exc
            last = f"{method} {safe_url} -> HTTP {exc.code}: {detail}"
        except Exception as exc:  # 网络抖动
            last = f"{method} {safe_url} -> {type(exc).__name__}: {exc}"
        if attempt < attempts:
            print(f"[release] {last}；重试 {attempt}/{attempts - 1}", file=sys.stderr, flush=True)
            time.sleep(2)
    raise PublishError(last)


def obtain_oidc_jwt() -> str:
    base = os.environ["ACTIONS_ID_TOKEN_REQUEST_URL"]
    token = os.environ["ACTIONS_ID_TOKEN_REQUEST_TOKEN"]
    url = f"{base}{'&' if '?' in base else '?'}{urllib.parse.urlencode({'audience': OIDC_AUDIENCE})}"
    headers = {"Authorization": f"bearer {token}", "User-Agent": USER_AGENT}
    req = urllib.request.Request(url, headers=headers, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
    except Exception as exc:
        raise PublishError(f"获取 Actions OIDC JWT 失败: {type(exc).__name__}: {exc}") from exc
    value = payload.get("value")
    if not value:
        raise PublishError(f"Actions OIDC 响应缺少 value: {str(payload)[:200]}")
    return value


def obtain_ci_credential() -> str:
    """Codemagic 等无 GitHub OIDC 的 CI 用 RELEASE_CI_KEY，否则走 Actions OIDC JWT。"""
    key = os.environ.get("RELEASE_CI_KEY", "").strip()
    if key:
        return key
    return obtain_oidc_jwt()


def publish_one(platform: str, file_path: Path, version: str, jwt: str) -> dict:
    if not file_path.is_file():
        raise PublishError(f"{platform} 包不存在: {file_path}")
    file_name = file_path.name
    print(f"[release] === {platform} : {file_name} ===", flush=True)

    print("[release] 换取 CI 上传票据", flush=True)
    ticket = request_json("POST", f"{RELEASE_BASE}/token", {
        "app": RELEASE_APP, "platform": platform, "tag": version, "fileName": file_name,
    }, bearer=jwt)
    token = ticket.get("token")
    if not token:
        raise PublishError(f"换票响应缺少 token: {str(ticket)[:200]}")

    print("[release] 获取 R2 预签名上传地址", flush=True)
    upload = request_json("POST", f"{RELEASE_BASE}/upload-url", {
        "fileName": file_name, "contentType": "application/octet-stream",
    }, bearer=token)
    upload_url = upload.get("url")
    if not upload_url:
        raise PublishError(f"upload-url 响应缺少 url: {str(upload)[:200]}")

    content = file_path.read_bytes()
    put_req = urllib.request.Request(
        upload_url, data=content,
        headers={"Content-Type": "application/octet-stream", "User-Agent": USER_AGENT},
        method="PUT",
    )
    try:
        with urllib.request.urlopen(put_req, timeout=180) as resp:
            if not 200 <= resp.status < 300:
                raise PublishError(f"R2 PUT -> HTTP {resp.status}")
    except urllib.error.HTTPError as exc:
        raise PublishError(f"R2 PUT -> HTTP {exc.code}: {exc.read().decode('utf-8', 'replace').strip()[:400]}") from exc
    except Exception as exc:
        raise PublishError(f"R2 PUT -> {type(exc).__name__}: {exc}") from exc

    sha256 = hashlib.sha256(content).hexdigest()
    md5 = hashlib.md5(content).hexdigest()
    print(f"[release] 上传完成 ({len(content)} bytes)，登记发布记录", flush=True)
    return request_json("POST", f"{RELEASE_BASE}/publish", {
        "fileName": file_name,
        "version": version,
        "sha256": sha256,
        "md5": md5,
        "size": len(content),
        "commitSha": os.environ.get("GITHUB_SHA", ""),
        "runId": os.environ.get("GITHUB_RUN_ID", ""),
    }, bearer=token)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("version", help="输出供 GitHub Actions 使用的 name / code")
    pub = sub.add_parser("publish", help="上传并登记双端发布包")
    pub.add_argument("--android", required=True, type=Path)
    pub.add_argument("--windows", required=True, type=Path)
    args = parser.parse_args()

    try:
        version, code = read_version()
        if args.command == "version":
            print(f"name={version}")
            print(f"code={code}")
            return 0
        credential = obtain_ci_credential()
        publish_one("android", args.android, version, credential)
        publish_one("windows", args.windows, version, credential)
        print(f"[release] 双端 v{version} 发布完成", flush=True)
        return 0
    except PublishError as exc:
        print(f"::error title=Personal release failed::{exc}", file=sys.stderr, flush=True)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
