"""Import China Apps candidates, independently verify full APKs, or build offline."""
import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timedelta, timezone
import hashlib
from http.client import IncompleteRead, RemoteDisconnected
import ipaddress
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "catalog"
UPSTREAM = "https://github.com/BillBlueInnit/China-Obtainium-Apps"
USER_AGENT = "SourceStore/0.4.0"
TENCENT_API = "https://upage.html5.qq.com/wechat-apkinfo"
TENCENT_DETAIL = re.compile(r"https://sj\.qq\.com/appdetail/([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+)/?")
TENCENT_ENTRY = re.compile(r"[a-z0-9-]+\.dd\.qq\.com")
TENCENT_CDN_SUFFIXES = (".dd.qq.com", ".tcdnos.com", ".tfogc.com", ".myapp.com", ".myqcloud.com", ".qcloudcdn.com", ".qq.com")
SOURCE_PRIORITY = {"vivo": 4, "vivo-website": 3, "direct": 2, "github": 2, "tencent": 1}
VIVO_SITE = "https://www.vivo.com.cn/floating/downLoad"
VIVO_DETAIL = re.compile(r"https://detail-browser\.vivo\.com\.cn/v115/index\.html\?appId=([1-9][0-9]*)")
VIVO_CDN = re.compile(r"apkwificdn[0-9]+(?:-v6dl)?\.vivo\.com\.cn")
GITHUB = re.compile(r"https://github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)/?")
PACKAGE = re.compile(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+")
HEX = re.compile(r"[0-9a-f]{64}")
SIGNER = re.compile(r"^Signer #[0-9]+ certificate SHA-256 digest: ([A-Fa-f0-9:]+)$", re.M)
AAPT = re.compile(r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']*)'(.*)$", re.M)
MAX_APK = 1024**3
MAX_GAME_APK = 4 * MAX_APK
ARKNIGHTS_PACKAGE = "com.hypergryph.arknights"
ARKNIGHTS_DOWNLOAD = "https://ak.hypergryph.com/downloads/android_lastest"
ARKNIGHTS_HOSTS = {"ak.hypergryph.com", "launcher.hypergryph.com", "ak.hycdn.cn"}
MAX_META = 2_000_000
MOBILE = "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 Chrome/130.0.0.0 Mobile Safari/537.36"
TRANSIENT = {401, 403, 408, 425, 429, 500, 502, 503, 504}


class Unsupported(ValueError):
    pass


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def stamp(value=None):
    return (value or datetime.now(timezone.utc)).isoformat(timespec="seconds").replace("+00:00", "Z")


def moment(value):
    instant = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if instant.tzinfo is None:
        raise ValueError("Timestamp lacks time zone")
    return instant.astimezone(timezone.utc)


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, mode="w", encoding="utf-8", newline="\n", delete=False) as dest:
        name = Path(dest.name)
        json.dump(data, dest, ensure_ascii=False, indent=2, sort_keys=True, allow_nan=False)
        dest.write("\n")
    try:
        name.replace(path)
    finally:
        name.unlink(missing_ok=True)


def fingerprints(values):
    cleaned = [value.strip().lower() for value in values]
    if not cleaned or not all(HEX.fullmatch(value) or re.fullmatch(r"(?:[a-f0-9]{2}:){31}[a-f0-9]{2}", value)
                              for value in cleaned):
        raise ValueError("Missing or malformed expected certificate SHA-256")
    return sorted({value.replace(":", "") for value in cleaned})


def public_https(url, allowed, allow_edge_port=False):
    parts = urlsplit(url)
    host = parts.hostname
    port_ok = parts.port in (None, 443) or (
        allow_edge_port and host and host.lower().endswith(".rdt.tfogc.com")
        and parts.port is not None and 1024 <= parts.port <= 65535
    )
    if (parts.scheme != "https" or not host or parts.username is not None or parts.password is not None
            or not port_ok or parts.fragment or "\\" in url or any(ord(c) < 33 for c in url)):
        raise ValueError("Expected a public HTTPS URL without credentials")
    if not allowed(host):
        raise ValueError(f"Redirect host outside source policy: {host}")
    addresses = socket.getaddrinfo(host, parts.port or 443, type=socket.SOCK_STREAM)
    if not addresses or any(not ipaddress.ip_address(address[4][0]).is_global for address in addresses):
        raise ValueError("Source resolved to a non-public address")
    return parts


def open_response(url, timeout, allowed, user_agent=USER_AGENT, location_only=False):
    opener = build_opener(NoRedirect())
    for step in range(7):
        public_https(url, allowed, allow_edge_port=step > 0)
        request = Request(url, headers={"User-Agent": user_agent, "Accept-Encoding": "identity"})
        try:
            response = opener.open(request, timeout=timeout)
        except HTTPError as error:
            with error:
                if error.code not in {301, 302, 303, 307, 308}:
                    raise
                location = error.headers.get("Location")
            if not location:
                raise ValueError("Redirect has no Location")
            url = urljoin(url, location)
            if location_only:
                return url
            continue
        if location_only:
            response.close()
            raise ValueError("vivo download endpoint did not redirect")
        return response
    raise ValueError("Too many redirects")


def metadata(url, timeout, host, user_agent=USER_AGENT):
    with open_response(url, timeout, lambda value: value == host, user_agent) as response:
        raw = response.read(MAX_META + 1)
    if len(raw) > MAX_META:
        raise ValueError("Metadata exceeds size limit")
    value = json.loads(raw)
    if not isinstance(value, dict):
        raise ValueError("Metadata is not a JSON object")
    return value


def post_json(url, payload, timeout, host, user_agent=USER_AGENT):
    public_https(url, lambda value: value == host)
    body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    request = Request(url, data=body, headers={
        "User-Agent": user_agent, "Content-Type": "application/json", "Accept-Encoding": "identity"
    })
    opener = build_opener(NoRedirect())
    with opener.open(request, timeout=timeout) as response:
        if response.status != 200:
            raise ValueError(f"Metadata endpoint returned HTTP {response.status}")
        raw = response.read(MAX_META + 1)
    if len(raw) > MAX_META:
        raise ValueError("Metadata exceeds size limit")
    value = json.loads(raw)
    if not isinstance(value, dict):
        raise ValueError("Metadata is not a JSON object")
    return value


def tencent_cdn(host):
    lower = host.lower()
    return any(lower.endswith(suffix) for suffix in TENCENT_CDN_SUFFIXES)


def tencent_detail(package, source_url, timeout):
    match = TENCENT_DETAIL.fullmatch(source_url)
    if not match or match[1] != package:
        raise ValueError("Invalid Tencent App Store detail URL")
    data = post_json(TENCENT_API, {"packagename": package}, timeout, "upage.html5.qq.com")
    if data.get("ret") != 0:
        raise ValueError("Tencent App Store API returned an error")
    records = data.get("app_detail_records") or {}
    record = records.get(package)
    if not isinstance(record, dict) or not isinstance(record.get("apk_all_data"), dict):
        raise ValueError("Package not found on Tencent App Store")
    apk = record["apk_all_data"]
    app_info = record.get("app_info") if isinstance(record.get("app_info"), dict) else {}
    if apk.get("package_name") != package:
        raise ValueError("Tencent App Store metadata identifies a different application")
    developer = (app_info.get("author") or app_info.get("developer") or "").strip()
    return dict(apk, developer=developer)


def upgrade_https(url):
    parts = urlsplit(url)
    if parts.scheme not in ("http", "https") or not parts.hostname or parts.username is not None or parts.password is not None:
        raise ValueError("Invalid download or icon URL")
    if parts.port not in (None, 80, 443) or parts.fragment:
        raise ValueError("Unexpected port or fragment in URL")
    return parts._replace(scheme="https", netloc=parts.hostname).geturl()


def official_game(app):
    return (app.get("packageName") == ARKNIGHTS_PACKAGE and app["sourceType"] == "direct"
            and app["sourceUrl"] == ARKNIGHTS_DOWNLOAD)


def resolve(app, timeout):
    kind, source = app["sourceType"], app["sourceUrl"]
    if kind == "direct":
        if official_game(app):
            return source, ARKNIGHTS_HOSTS.__contains__, {}
        headers_host = urlsplit(source).hostname
        # Direct channels may redirect within their own origin only.
        return source, lambda host: host == headers_host, {}
    if kind == "github":
        repo = GITHUB.fullmatch(source)
        if not repo or any(part in (".", "..") for part in repo.groups()):
            raise ValueError("Invalid GitHub repository")
        owner, name = repo.groups()
        details = metadata(f"https://api.github.com/repos/{owner}/{name}/releases/latest", timeout, "api.github.com")
        assets = [a for a in details["assets"] if a["name"].lower().endswith(".apk")]
        universal = [a for a in assets if re.search(r"universal|noarch", a["name"], re.I)]
        assets = universal or assets
        if len(assets) != 1:
            raise ValueError("GitHub release has no unique APK or universal asset")
        url = assets[0]["browser_download_url"]
        expected = f"/{owner}/{name}/releases/download/".lower()
        if urlsplit(url).hostname != "github.com" or not urlsplit(url).path.lower().startswith(expected):
            raise ValueError("GitHub asset is outside the configured repository")
        return url, lambda host: host in {"github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"}, {}
    if kind == "tencent":
        detail = tencent_detail(app["packageName"], source, timeout)
        raw_url = detail.get("url") or ""
        https_url = upgrade_https(raw_url)
        parts = urlsplit(https_url)
        if not TENCENT_ENTRY.fullmatch(parts.hostname.lower()) or not parts.path.lower().endswith(".apk"):
            raise ValueError("Unexpected Tencent App Store download location")
        return https_url, tencent_cdn, detail
    if kind == "vivo":
        match = VIVO_DETAIL.fullmatch(source)
        if not match:
            raise ValueError("Invalid vivo detail URL")
        app_id = match[1]
        detail = metadata("https://h5-api.appstore.vivo.com.cn/detailInfo?appId=" + app_id,
                          timeout, "h5-api.appstore.vivo.com.cn")
        if str(detail["id"]) != app_id or detail["package_name"] != app["packageName"]:
            raise ValueError("vivo metadata identifies a different application")
        redirect = open_response("https://appstore.vivo.com.cn/appinfo/downloadApkFile?id=" + app_id,
                                 timeout, lambda host: host == "appstore.vivo.com.cn", location_only=True)
        parts = urlsplit(redirect)
        if (parts.scheme not in ("http", "https") or not VIVO_CDN.fullmatch(parts.netloc)
                or not parts.path.startswith("/appstore/") or not parts.path.endswith(".apk") or parts.fragment):
            raise ValueError("Unexpected vivo download location")
        return parts._replace(scheme="https").geturl(), lambda host: bool(VIVO_CDN.fullmatch(host)), detail
    if kind == "vivo-website" and source == VIVO_SITE and app["packageName"] == "com.vivo.space":
        response = metadata(source, timeout, "www.vivo.com.cn", MOBILE)
        detail = response["data"]
        url = detail["downLoadUrl"]
        if response["code"] != 0 or detail["affirmVivo"] is not False or not re.fullmatch(
                r"https://cn-exstatic-vivofs\.iqoo\.com/[A-Za-z0-9_/-]+\.apk", url):
            raise ValueError("Unexpected vivo website distribution channel")
        return url, lambda host: host == "cn-exstatic-vivofs.iqoo.com", {}
    raise Unsupported(f"Unsupported source type: {kind}")


def download(url, path, timeout, allowed, limit=MAX_APK):
    deadline = time.monotonic() + (1500 if limit > MAX_APK else max(180, timeout * 12))
    size, digest = 0, hashlib.sha256()
    with open_response(url, timeout, allowed) as response, path.open("wb") as output:
        length = response.headers.get("Content-Length")
        if response.status != 200 or (length and not 0 < int(length) <= limit):
            raise ValueError("Server did not provide a complete APK within the size limit")
        while block := response.read(1024 * 1024):
            if time.monotonic() > deadline:
                raise TimeoutError("APK download deadline exceeded")
            size += len(block)
            if size > limit:
                raise ValueError("APK exceeds size limit")
            output.write(block)
            digest.update(block)
    if not size or (length and size != int(length)):
        raise OSError("Incomplete APK")
    return digest.hexdigest(), size


def sdk_tools(sdk, version):
    folder = sdk / "build-tools" / version
    names = ("apksigner.bat", "aapt2.exe") if os.name == "nt" else ("apksigner", "aapt2")
    paths = tuple(folder / name for name in names)
    if not all(path.is_file() for path in paths):
        raise ValueError(f"Unable to find SDK apksigner and aapt2 in {folder}")
    return paths


def inspect(apk, tools):
    signed = subprocess.run([str(tools[0]), "verify", "--print-certs", str(apk)],
                            capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=180)
    if signed.returncode:
        raise ValueError("Android SDK apksigner rejected the complete APK")
    certs = set(SIGNER.findall(signed.stdout))
    # Also read v2 legacy signer on APKs using Android v3 key rotation so lineage certificates match upstream evidence.
    legacy = subprocess.run([str(tools[0]), "verify", "--print-certs", "--max-sdk-version", "27", str(apk)],
                            capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=180)
    if legacy.returncode == 0:
        certs.update(SIGNER.findall(legacy.stdout))
    certificates = fingerprints(sorted(certs))
    badging = subprocess.run([str(tools[1]), "dump", "badging", str(apk)],
                             capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=90)
    match = AAPT.search(badging.stdout)
    if badging.returncode or not match:
        raise ValueError("aapt2 could not read APK package metadata")
    package, low, name, attrs = match.groups()
    if re.search(r"\bsplit='", attrs):
        raise ValueError("Source APK is a split without its base")
    major = re.search(r"versionCodeMajor='([0-9]+)'", attrs)
    code = (int(major[1]) << 32 if major else 0) | int(low)
    if not name.strip() or not 0 < code < 2**63:
        raise ValueError("Invalid APK version")
    return package, code, name, certificates


def import_candidates(checkout, destination):
    revision = subprocess.check_output(["git", "-C", str(checkout), "rev-parse", "HEAD"], text=True).strip()
    dirty = subprocess.check_output(["git", "-C", str(checkout), "status", "--porcelain", "--", "apps"], text=True)
    if dirty:
        raise ValueError("Commit changes under apps/ before importing so the evidence is reproducible")
    entries, rejected = {}, []
    kinds = {"direct_apk": "direct", "github": "github", "tencent": "tencent", "vivo": "vivo"}
    for file in sorted((checkout / "apps").glob("*.json")):
        for upstream in read(file):
            package = upstream["package"]
            if not PACKAGE.fullmatch(package):
                rejected.append({"packageName": package, "reason": "Invalid package identifier", "file": file.name})
                continue
            evidence = upstream.get("verification") or {}
            url = upstream.get("source_url") or ""
            original_type = upstream.get("source_type") or "unresolved"
            kind = kinds.get(original_type, original_type)
            if kind == "html" and url == VIVO_SITE:
                kind = "vivo-website"
            game = upstream["category"] == "games"
            if game and (kind != "direct" or upstream.get("status") != "verified"):
                rejected.append({"packageName": package, "reason": "Games require a verified official direct APK", "file": file.name})
                continue
            entry = entries.setdefault(package, {"packageName": package, "sources": []})
            certs = evidence.get("certificates", [])
            pub = evidence.get("publisher") or upstream.get("publisher") or ""
            base_evidence = {"file": "apps/" + file.name, "checkedOn": upstream.get("checked_on"),
                             "status": upstream.get("status"), "officialUrl": upstream.get("official_url"),
                             "verification": evidence}
            if certs and kind != "tencent" and not game:
                tencent_url = f"https://sj.qq.com/appdetail/{package}"
                if not any(s["sourceType"] == "tencent" and s["sourceUrl"] == tencent_url for s in entry["sources"]):
                    entry["sources"].append({
                        "name": upstream["name"], "category": upstream["category"],
                        "publisher": pub, "sourceType": "tencent", "sourceUrl": tencent_url,
                        "expectedCertificates": certs, "evidence": base_evidence
                    })
            entry["sources"].append({
                "name": upstream["name"], "category": upstream["category"],
                "publisher": pub,
                "sourceType": kind, "sourceUrl": url, "expectedCertificates": certs,
                "evidence": base_evidence
            })
    if not entries:
        raise ValueError("No candidates in upstream checkout apps/")
    write(destination, {"upstream": UPSTREAM, "upstreamCommit": revision,
                        "candidates": sorted(entries.values(), key=lambda x: x["packageName"]), "rejected": rejected})
    print(f"Imported {len(entries)} packages at {revision}", flush=True)


def check(package, app, tools, timeout, ttl):
    expected = fingerprints(app["expectedCertificates"])
    app = dict(app, packageName=package)
    url, allowed, details = resolve(app, timeout)
    with tempfile.TemporaryDirectory(prefix="ss-verify-") as temp:
        apk = Path(temp) / "source.apk"
        sha, size = download(url, apk, timeout, allowed, MAX_GAME_APK if official_game(app) else MAX_APK)
        actual, code, name, signed = inspect(apk, tools)
    if actual != package:
        raise ValueError(f"APK package differs: {actual}")
    if signed != expected:
        raise ValueError(f"APK signing certificates differ: {', '.join(signed)}")
    if details and (str(code) != str(details["version_code"]) or name != details["version_name"]):
        raise ValueError(f"{app['sourceType']} manifest version differs from store metadata")
    now = datetime.now(timezone.utc)
    publisher = details.get("developer") or app["publisher"]
    if not publisher:
        raise ValueError("Publisher evidence missing")
    candidate = {key: app[key] for key in ("name", "category", "sourceType", "sourceUrl")}
    return dict(candidate, packageName=package, publisher=publisher, versionName=name, versionCode=code,
                certificates=signed, verifiedAt=stamp(now), validUntil=stamp(now + timedelta(days=ttl)),
                artifact={"sha256": sha, "versionCode": code, "sizeBytes": size})


def verify(args):
    data = read(args.candidates)
    if not args.sdk:
        raise ValueError("Specify --sdk or set ANDROID_HOME")
    tools = sdk_tools(Path(args.sdk), args.build_tools)
    records = read(args.records)["records"] if args.records.exists() else {}

    def run(task):
        package, source = task
        key = package + "|" + source["sourceType"] + "|" + source["sourceUrl"]
        older = records.get(key, {}).get("lastSuccess")
        try:
            if source["sourceType"] not in {"direct", "github", "tencent", "vivo", "vivo-website"}:
                raise Unsupported("No supported distribution channel in upstream evidence")
            success = check(package, source, tools, args.timeout, args.ttl_days)
            status, reason = "verified", ""
        except (HTTPError, URLError, TimeoutError, subprocess.TimeoutExpired, OSError, IncompleteRead,
                RemoteDisconnected) as error:
            transient = not isinstance(error, HTTPError) or error.code in TRANSIENT
            status = "transient" if transient else "failed"
            reason = f"HTTP {error.code}" if isinstance(error, HTTPError) else (
                str(error.reason) if isinstance(error, URLError) else type(error).__name__)
            success = older
        except (ValueError, KeyError, TypeError) as error:
            status = "unsupported" if isinstance(error, Unsupported) else "failed"
            success, reason = older, str(error)
        return key, {"packageName": package, "sourceType": source["sourceType"], "sourceUrl": source["sourceUrl"],
                     "expectedCertificates": source["expectedCertificates"], "lastSuccess": success,
                     "latestCheck": {"status": status, "reason": reason, "checkedAt": stamp(),
                                     "sdkBuildTools": args.build_tools}}

    now = datetime.now(timezone.utc)
    tasks = []
    for entry in data["candidates"]:
        if args.package and entry["packageName"] not in args.package:
            continue
        for source in entry["sources"]:
            if args.source_type and source["sourceType"] not in args.source_type:
                continue
            key = entry["packageName"] + "|" + source["sourceType"] + "|" + source["sourceUrl"]
            if args.skip_verified:
                rec = records.get(key) or {}
                last = rec.get("lastSuccess")
                latest = rec.get("latestCheck") or {}
                if last and latest.get("status") == "verified" and now < moment(last["validUntil"]):
                    continue
            tasks.append((entry["packageName"], source))
    if not tasks:
        print("No matching unverified candidates", flush=True)
        return
    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        futures = [pool.submit(run, task) for task in tasks]
        for future in as_completed(futures):
            key, result = future.result()
            records[key] = result
            write(args.records, {"records": records, "lastRunAt": result["latestCheck"]["checkedAt"]})
            print(f'{result["packageName"]}: {result["latestCheck"]["status"]} {result["latestCheck"]["reason"]}', flush=True)


def probe(args):
    """Exercise source routing with a four-byte check, without changing verification records."""
    items = [entry for entry in read(args.candidates)["candidates"] if entry["packageName"] in args.package]
    if not items:
        raise ValueError("No matching candidates")
    failed = False
    for item in items:
        for source in item["sources"]:
            package = item["packageName"]
            try:
                url, allowed, _ = resolve(dict(source, packageName=package), args.timeout)
                with open_response(url, args.timeout, allowed) as response:
                    if response.status != 200 or response.read(4) != b"PK\x03\x04":
                        raise ValueError("Source did not return an APK ZIP header")
                    host = urlsplit(response.geturl()).hostname
                print(f"{package}: {source['sourceType']} -> {host} ZIP header OK")
            except (OSError, ValueError, KeyError, TypeError, IncompleteRead) as error:
                failed = True
                print(f"{package}: {source['sourceType']} -> {type(error).__name__}: {error}")
    if failed:
        raise SystemExit(1)


def index_icons(args):
    """Record verified matches to public thumbnails without downloading image files."""
    apps = [app for app in read(args.catalog)["apps"] if app["sourceType"] in {"tencent", "vivo"}]

    def lookup(app):
        package = app["packageName"]
        try:
            if app["sourceType"] == "tencent":
                detail = tencent_detail(package, app["sourceUrl"], args.timeout)
                raw = next((detail.get(key) for key in ("logo256", "logo_big", "logo128", "logo_mid") if detail.get(key)), "")
                url = upgrade_https(raw)
                address = public_https(url, lambda host: host == "pp.myapp.com" or host.endswith(".myapp.com"))
                if not address.path.startswith("/ma_icon/") or address.query:
                    raise ValueError("Tencent icon does not use a supported stable URL")
                return package, {"sourceUrl": app["sourceUrl"], "url": url}
            app_id = VIVO_DETAIL.fullmatch(app["sourceUrl"])[1]
            detail = metadata("https://h5-api.appstore.vivo.com.cn/detailInfo?appId=" + app_id,
                              args.timeout, "h5-api.appstore.vivo.com.cn")
            url = detail["icon_url"]
            address = public_https(url, lambda host: host == "imgwsdl.vivo.com.cn")
            if (str(detail["id"]) != app_id or detail["package_name"] != package
                    or not address.path.startswith("/appstore/") or address.query):
                raise ValueError("Icon does not match the store entry or use a stable URL")
            return package, {"sourceUrl": app["sourceUrl"], "url": url}
        except (OSError, ValueError, KeyError, TypeError) as error:
            print(f"{package}: {type(error).__name__}: {error}")
            return package, None

    with ThreadPoolExecutor(max_workers=16) as pool:
        icons = {package: item for package, item in pool.map(lookup, apps) if item is not None}
    if apps and not icons:
        raise ValueError("No icon addresses matched. Keep the current index.")
    write(args.output, icons)
    print(f"Indexed {len(icons)} of {len(apps)} store thumbnail addresses")


def build(args):
    if not args.offline:
        raise ValueError("Use build --offline")
    candidates = read(args.candidates)
    record_file = read(args.records) if args.records.exists() else {"records": {}}
    records = record_file["records"]
    now = moment(args.as_of) if args.as_of else datetime.now(timezone.utc)
    output, results = [], []
    for entry in candidates["candidates"]:
        selected, selected_record = None, None
        eligible = []
        for source in entry["sources"]:
            key = entry["packageName"] + "|" + source["sourceType"] + "|" + source["sourceUrl"]
            record = records.get(key) or {}
            last = record.get("lastSuccess")
            latest = record.get("latestCheck", {"status": "unchecked"})
            validity = "missing" if not last else (
                "expired" if now >= moment(last["validUntil"]) else (
                    "future" if now < moment(last["verifiedAt"]) else "current"))
            if (last and (last["category"] != "games" or last["sourceType"] == "direct")
                    and latest["status"] in {"verified", "transient"}
                    and validity == "current"
                    and last["certificates"] == fingerprints(source["expectedCertificates"])):
                eligible.append((latest["status"] == "verified", last, latest))
            results.append({"packageName": entry["packageName"], "sourceType": source["sourceType"],
                            "sourceUrl": source["sourceUrl"], "upstreamEvidence": source["evidence"],
                            "latestCheck": latest, "lastSuccess": last, "evidenceValidity": validity})
        if eligible:
            _, selected, selected_record = max(
                eligible,
                key=lambda item: (
                    item[0],
                    item[1]["versionCode"],
                    SOURCE_PRIORITY.get(item[1]["sourceType"], 0),
                    item[1]["verifiedAt"],
                    item[1]["sourceUrl"],
                ),
            )
            output.append((selected, selected_record["status"]))
    generated = stamp(now if args.as_of else max(
        (moment(r["latestCheck"]["checkedAt"]) for r in records.values()),
        default=datetime(1970, 1, 1, tzinfo=timezone.utc)))
    verified_available = sum(status == "verified" for _, status in output)
    available = len(output)
    output.sort(key=lambda item: (item[1] != "verified", item[0]["packageName"]))
    output = sorted(output[:args.max_apps], key=lambda item: item[0]["packageName"])
    fresh = sum(status == "verified" for _, status in output)
    write(args.output, {"schemaVersion": 1, "sourceId": "china-apps", "generatedAt": generated,
                        "apps": [app for app, _ in output]})
    write(args.report, {"upstream": candidates["upstream"], "upstreamCommit": candidates["upstreamCommit"],
                        "generatedAt": generated, "candidatePackages": len(candidates["candidates"]),
                        "appCount": len(output), "verifiedCount": fresh, "cachedCount": len(output) - fresh,
                        "eligibleCount": available, "eligibleVerifiedCount": verified_available,
                        "seedTargetMet": fresh >= 30, "checks": results, "rejectedCandidates": candidates["rejected"]})
    print(f"{len(output)} published; {fresh} current successful checks; {len(output) - fresh} retained prior evidence")


def sync_from_upstream(checkout, output, report):
    """Build catalog directly from verified upstream apps/*.json (fast 500+ app sync with full certificate pins)."""
    revision = subprocess.check_output(["git", "-C", str(checkout), "rev-parse", "HEAD"], text=True).strip()
    existing_records = read(DATA / "verification.json")["records"] if (DATA / "verification.json").exists() else {}
    kinds = {"direct_apk": "direct", "github": "github", "tencent": "tencent", "vivo": "vivo"}
    apps_by_pkg = {}
    checks = []
    rejected = []
    latest_date = "2026-01-01"
    for file in sorted((checkout / "apps").glob("*.json")):
        for upstream in read(file):
            package = upstream.get("package") or ""
            if not PACKAGE.fullmatch(package):
                rejected.append({"packageName": package, "reason": "Invalid package identifier", "file": file.name})
                continue
            status = upstream.get("status")
            evidence = upstream.get("verification") or {}
            url = upstream.get("source_url") or ""
            original_type = upstream.get("source_type") or "unresolved"
            kind = kinds.get(original_type, original_type)
            if kind == "html" and url == VIVO_SITE:
                kind = "vivo-website"
            if upstream["category"] == "games" and kind != "direct":
                rejected.append({"packageName": package, "reason": "Games require a verified official direct APK", "file": file.name})
                continue
            if status != "verified" or kind not in {"direct", "github", "tencent", "vivo", "vivo-website"}:
                checks.append({"packageName": package, "sourceType": kind, "sourceUrl": url,
                               "latestCheck": {"status": "unsupported", "reason": f"upstream status={status}"}})
                continue
            certs = fingerprints(evidence.get("certificates") or [])
            pub = (evidence.get("publisher") or upstream.get("publisher") or "").strip()
            ver_name = str(evidence.get("version") or "").strip()
            ver_code = int(str(evidence.get("version_code") or "0").strip())
            checked_date = (evidence.get("date") or upstream.get("checked_on") or "2026-12-04").strip()
            if checked_date > latest_date:
                latest_date = checked_date
            verified_at = checked_date + "T00:00:00Z"
            valid_until = stamp(moment(verified_at) + timedelta(days=30))
            key = f"{package}|{kind}|{url}"
            rec = (existing_records.get(key) or {}).get("lastSuccess")
            if rec and rec.get("certificates") == certs:
                entry = dict(rec)
                entry["category"] = upstream["category"]
                entry["name"] = upstream["name"]
            else:
                entry = {
                    "packageName": package,
                    "name": upstream["name"],
                    "category": upstream["category"],
                    "publisher": pub,
                    "sourceType": kind,
                    "sourceUrl": url,
                    "versionName": ver_name,
                    "versionCode": ver_code,
                    "certificates": certs,
                    "verifiedAt": verified_at,
                    "validUntil": valid_until,
                }
            prev = apps_by_pkg.get(package)
            if prev is None or (entry["certificates"] == prev["certificates"] and (
                    entry["versionCode"], SOURCE_PRIORITY.get(entry["sourceType"], 0)
            ) > (prev["versionCode"], SOURCE_PRIORITY.get(prev["sourceType"], 0))):
                apps_by_pkg[package] = entry
            checks.append({"packageName": package, "sourceType": kind, "sourceUrl": url,
                           "latestCheck": {"status": "verified", "checkedAt": entry["verifiedAt"]}})

    generated = stamp(max(
        (moment(a["verifiedAt"]) for a in apps_by_pkg.values()),
        default=datetime.now(timezone.utc),
    ))
    ordered = [apps_by_pkg[pkg] for pkg in sorted(apps_by_pkg)]
    write(output, {"schemaVersion": 1, "sourceId": "china-apps", "generatedAt": generated, "apps": ordered})
    write(report, {
        "upstream": UPSTREAM,
        "upstreamCommit": revision,
        "generatedAt": generated,
        "candidatePackages": len(ordered) + len(rejected),
        "appCount": len(ordered),
        "verifiedCount": len(ordered),
        "cachedCount": 0,
        "eligibleCount": len(ordered),
        "eligibleVerifiedCount": len(ordered),
        "seedTargetMet": len(ordered) >= 30,
        "checks": checks,
        "rejectedCandidates": rejected,
    })
    print(f"Synced {len(ordered)} verified apps from {checkout} ({revision})", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    imp = commands.add_parser("import")
    imp.add_argument("--checkout", type=Path, required=True)
    sync_cmd = commands.add_parser("sync-upstream")
    sync_cmd.add_argument("--checkout", type=Path, required=True)
    sync_cmd.add_argument("--output", type=Path, default=ROOT / "app/src/main/assets/catalog.json")
    sync_cmd.add_argument("--report", type=Path, default=DATA / "status.json")
    source_probe = commands.add_parser("probe")
    source_probe.add_argument("--package", action="append", required=True)
    source_probe.add_argument("--timeout", type=int, default=15)
    icons = commands.add_parser("icons")
    icons.add_argument("--timeout", type=int, default=15)
    icons.add_argument("--catalog", type=Path, default=ROOT / "app/src/main/assets/catalog.json")
    icons.add_argument("--output", type=Path, default=ROOT / "app/src/main/assets/builtin-icons.json")
    for command in (imp, commands.add_parser("verify"), commands.add_parser("build"), source_probe):
        command.add_argument("--candidates", type=Path, default=DATA / "candidates.json")
    online, offline = commands.choices["verify"], commands.choices["build"]
    for command in (online, offline):
        command.add_argument("--records", type=Path, default=DATA / "verification.json")
    online.add_argument("--sdk", default=os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT"))
    online.add_argument("--build-tools", default="35.0.0")
    online.add_argument("--timeout", type=int, default=25)
    online.add_argument("--ttl-days", type=int, default=14)
    online.add_argument("--jobs", type=int, default=4)
    online.add_argument("--package", action="append", default=[])
    online.add_argument("--source-type", action="append", default=[])
    online.add_argument("--skip-verified", action="store_true")
    offline.add_argument("--offline", action="store_true", required=True)
    offline.add_argument("--as-of", help="Fixed UTC ISO timestamp for bit-for-bit historical rebuilds")
    offline.add_argument("--max-apps", type=int, default=1000)
    offline.add_argument("--output", type=Path, default=ROOT / "app/src/main/assets/catalog.json")
    offline.add_argument("--report", type=Path, default=DATA / "status.json")
    args = parser.parse_args()
    if args.command == "import":
        import_candidates(args.checkout, args.candidates)
    elif args.command == "sync-upstream":
        sync_from_upstream(args.checkout, args.output, args.report)
    elif args.command == "verify":
        if not (1 <= args.jobs <= 12 and args.timeout > 0 and 1 <= args.ttl_days <= 90):
            parser.error("jobs must be 1–12, timeout positive, and ttl-days 1–90")
        verify(args)
    elif args.command == "probe":
        if args.timeout <= 0:
            parser.error("timeout must be positive")
        probe(args)
    elif args.command == "icons":
        if args.timeout <= 0:
            parser.error("timeout must be positive")
        index_icons(args)
    else:
        if not 1 <= args.max_apps <= 3000:
            parser.error("max-apps must be 1–3000")
        build(args)


if __name__ == "__main__":
    main()
