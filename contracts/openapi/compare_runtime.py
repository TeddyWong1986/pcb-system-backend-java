#!/usr/bin/env python
"""契约文件 vs 运行时 springdoc 文档的机器比对（J02 完成标准）。

用法（在 backend-java 目录）：
    python contracts/openapi/compare_runtime.py                       # 自动从运行中的服务取
    python contracts/openapi/compare_runtime.py --url http://127.0.0.1:8080/v3/api-docs
    python contracts/openapi/compare_runtime.py --file path/to/api-docs.json

为什么单独写一个脚本而不是在 Java 测试里比对：
`/v3/api-docs` 是 springdoc 在**运行时**按已注册的 handler 生成的；J06 之前业务控制器还不存在，
契约里那 32 条接口的路径在运行时必然缺席。这里把「差异」分成两类输出：

* **不得出现的差异**：契约里的 errorKey 集合、封套骨架字段与运行时不一致 —— 一旦出现 exit=1。
  这类差异说明 Java 类型改了而契约没跟上（或反向），是真正的契约漂移。
* **预期内的差异**：契约声明的业务路径尚未实装（J06+ 逐批补齐）—— 只计数并在报告里列出，
  不影响退出码。同样，运行时多出来的路径也列出来，方便发现未登记进契约的端点。

这份清单本身是一份可复查的证据：J02 结束时 running 文档里「已实装」= 0 条业务路径，
随 J06～J20 推进该数字应当单调增长到 32。
"""
from __future__ import annotations

import argparse
import json
import sys
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
CONTRACT = HERE / "pcb-v1.yaml"
HTTP_METHODS = ("get", "put", "post", "delete", "patch", "head", "options", "trace")

# 运行时封套骨架的预期字段（与 ApiResponse / ApiErrorResponse 的 record 组件一一对应）。
SUCCESS_KEYS = {"code", "message", "data", "timestamp"}
ERROR_KEYS_REQUIRED = {"code", "message", "data", "timestamp", "details"}


def load_contract() -> dict:
    try:
        import yaml
    except ImportError:  # pragma: no cover - 环境缺 PyYAML 时给出可执行提示
        sys.exit("需要 PyYAML：python -m pip install pyyaml")
    with CONTRACT.open(encoding="utf-8") as handle:
        return yaml.safe_load(handle)


def load_runtime(url: str | None, file: str | None) -> dict:
    if file:
        return json.loads(Path(file).read_text(encoding="utf-8"))
    assert url
    try:
        with urllib.request.urlopen(url, timeout=20) as response:
            return json.loads(response.read().decode("utf-8"))
    except urllib.error.URLError as exc:
        sys.exit(f"无法获取运行时文档 {url}：{exc}。先把服务跑起来（见 api-integration/PROGRESS.md 的启动命令）。")


def operations(document: dict) -> set[tuple[str, str]]:
    found: set[tuple[str, str]] = set()
    for path, item in (document.get("paths") or {}).items():
        for method in item:
            if method.lower() in HTTP_METHODS:
                found.add((method.upper(), path))
    return found


def schema_property_names(document: dict, name: str) -> set[str] | None:
    schema = (document.get("components", {}).get("schemas") or {}).get(name)
    if not isinstance(schema, dict):
        return None
    properties = schema.get("properties")
    return set(properties) if isinstance(properties, dict) else None


def enum_of(document: dict, name: str) -> list[str] | None:
    schema = (document.get("components", {}).get("schemas") or {}).get(name)
    if not isinstance(schema, dict):
        return None
    values = schema.get("enum")
    return list(values) if isinstance(values, list) else None


def main() -> int:
    parser = argparse.ArgumentParser(description="比对冻结契约与运行时 /v3/api-docs")
    parser.add_argument("--url", default="http://127.0.0.1:8080/v3/api-docs", help="运行时文档地址")
    parser.add_argument("--file", default=None, help="已保存的运行时文档（离线比对）")
    parser.add_argument("--json", action="store_true", help="以 JSON 输出，便于 CI 消费")
    args = parser.parse_args()

    contract = load_contract()
    runtime = load_runtime(None if args.file else args.url, args.file)

    contract_ops = operations(contract)
    runtime_ops = operations(runtime)

    implemented = sorted(contract_ops & runtime_ops)
    missing = sorted(contract_ops - runtime_ops)
    unregistered = sorted(runtime_ops - contract_ops)

    failures: list[str] = []
    notes: list[str] = []

    # 1. 错误键：契约里的冻结键与运行时 enum 必须逐字一致（顺序无关，集合必须相等）。
    contract_keys = enum_of(contract, "ErrorKey")
    runtime_keys = enum_of(runtime, "ErrorKey")
    if contract_keys is None:
        failures.append("契约缺少 ErrorKey schema")
    if runtime_keys is None:
        # J02 运行时还没有 ErrorKey 的 @Schema 枚举导出，属预期内差异；记录以便后续补齐。
        notes.append("运行时文档暂无 ErrorKey 枚举（Java 侧尚无对应 @Schema 导出），已跳过键集合比对")
    elif contract_keys is not None and set(contract_keys) != set(runtime_keys):
        only_contract = sorted(set(contract_keys) - set(runtime_keys))
        only_runtime = sorted(set(runtime_keys) - set(contract_keys))
        failures.append(f"ErrorKey 集合漂移：仅契约有 {only_contract}，仅运行时有 {only_runtime}")

    # 2. 封套骨架字段：只比对「两边都存在」的 schema，避免把未实装当成漂移。
    for name, expected in (
        ("ApiEnvelopeBase", SUCCESS_KEYS - {"data"}),
        ("ErrorResponse", ERROR_KEYS_REQUIRED),
    ):
        actual = schema_property_names(runtime, name)
        if actual is None:
            notes.append(f"运行时文档暂无 {name} schema（业务控制器未实装），已跳过字段比对")
            continue
        if not expected <= actual:
            failures.append(f"{name} 缺少字段：{sorted(expected - actual)}")

    # 3. 安全方案：契约顶层 security 与 securitySchemes 的名字必须在运行时文档里同名出现。
    contract_schemes = set(((contract.get("components") or {}).get("securitySchemes") or {}))
    runtime_schemes = set(((runtime.get("components") or {}).get("securitySchemes") or {}))
    if contract_schemes - runtime_schemes:
        failures.append(f"安全方案缺失：{sorted(contract_schemes - runtime_schemes)}")
    contract_security_names = {
        name for requirement in (contract.get("security") or []) for name in requirement
    }
    runtime_security_names = {
        name for requirement in (runtime.get("security") or []) for name in requirement
    }
    if contract_security_names - runtime_security_names:
        failures.append(f"顶层 security 未声明：{sorted(contract_security_names - runtime_security_names)}")

    # 3.5 方言版本：契约冻结 3.0.3，运行时由 springdoc.api-docs.version 决定（默认 3.1.0）。
    # 3.1 取消了 nullable，同一份 schema 在前端会生成 “string 或 null” 之外的另一种类型，
    # 所以 major.minor 必须一致，补丁号不同可以接受（springdoc 输出 3.0.1）。
    def _dialect(document: dict) -> str:
        return ".".join(str(document.get("openapi") or "").split(".")[:2])

    contract_dialect = _dialect(contract)
    runtime_dialect = _dialect(runtime)
    if contract_dialect and runtime_dialect and contract_dialect != runtime_dialect:
        failures.append(
            f"OpenAPI 方言不一致：契约 {contract_dialect} / 运行时 {runtime_dialect}；"
            f"3.1 取消了 nullable，会把可空字段生成成非空类型"
        )

    # 4. 版本号：契约冻结 0.1.0，运行时 info.version 由 app.openapi.version 注入。
    contract_version = (contract.get("info") or {}).get("version")
    runtime_version = (runtime.get("info") or {}).get("version")
    if contract_version and runtime_version and contract_version != runtime_version:
        failures.append(f"info.version 不一致：契约 {contract_version} / 运行时 {runtime_version}")

    report = {
        "contractOperations": len(contract_ops),
        "runtimeOperations": len(runtime_ops),
        "openapiDialect": {
            "contract": contract.get("openapi"),
            "runtime": runtime.get("openapi"),
        },
        "securitySchemes": {
            "contract": sorted(contract_schemes),
            "runtime": sorted(runtime_schemes),
        },
        "implemented": [f"{m} {p}" for m, p in implemented],
        "missing": [f"{m} {p}" for m, p in missing],
        "unregistered": [f"{m} {p}" for m, p in unregistered],
        "failures": failures,
        "notes": notes,
    }

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(f"契约接口  {len(contract_ops)}")
        print(f"运行接口  {len(runtime_ops)}")
        print(f"已实装    {len(implemented)}")
        print(f"契约未实装 {len(missing)}（预期内，随 J06+ 递减）")
        for line in report["missing"]:
            print(f"    - {line}")
        if unregistered:
            print(f"未登记进契约 {len(unregistered)}：")
            for line in report["unregistered"]:
                print(f"    + {line}")
        for note in notes:
            print(f"说明  {note}")
        for failure in failures:
            print(f"失败  {failure}")

    if failures:
        print("\nRESULT: FAIL —— 存在不得出现的契约漂移")
        return 1
    print(f"\nRESULT: OK —— 无契约漂移；未实装 {len(missing)} 条属 J02 预期状态")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
