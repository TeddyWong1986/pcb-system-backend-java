"""Validate the M1 OpenAPI contract against the JSON Schema for OpenAPI 3.0.

Run from `backend-java/`:

    python -B contracts/openapi/validate_contract.py

Exit codes: 0 = valid, 1 = invalid (problems printed), 2 = tooling missing.

The output is intentionally a short, quotable block: `JAVA-TEST-REPORT.md` records it verbatim.
"""

from __future__ import annotations

import io
import sys
from pathlib import Path

CONTRACT = Path(__file__).with_name("pcb-v1.yaml")

# Environment facts the contract must agree with, checked after schema validation.
EXPECTED_OPERATIONS = 32
EXPECTED_ERROR_KEYS = [
    "MALFORMED_REQUEST",
    "INVALID_CREDENTIALS",
    "UNAUTHENTICATED",
    "CSRF_TOKEN_INVALID",
    "FORBIDDEN",
    "NOT_FOUND",
    "STALE_VERSION",
    "COMPANY_ARCHIVED",
    "CONTACT_ARCHIVED",
    "DUPLICATE_DOMAIN",
    "DUPLICATE_CONTACT_EMAIL",
    "STATE_CONFLICT",
    "IDEMPOTENCY_CONFLICT",
    "IDEMPOTENCY_IN_PROGRESS",
    "VALIDATION_FAILED",
    "PAGE_SIZE_EXCEEDED",
    "UNSUPPORTED_SORT",
    "UNSUPPORTED_FILTER",
    "RATE_LIMITED",
    "AI_NOT_CONFIGURED",
    "AI_AUTH_FAILED",
    "AI_UPSTREAM_ERROR",
    "SERVICE_UNAVAILABLE",
    "AI_TIMEOUT",
    "INTERNAL_ERROR",
]
HTTP_METHODS = ("get", "post", "put", "patch", "delete", "head", "options")


def fail(message: str) -> int:
    print(f"INVALID: {message}")
    return 1


def main() -> int:
    try:
        import yaml
    except ModuleNotFoundError:
        print("MISSING: PyYAML (pip install pyyaml)")
        return 2
    try:
        from openapi_spec_validator import validate
    except ModuleNotFoundError:
        print("MISSING: openapi-spec-validator (pip install openapi-spec-validator==0.7.1)")
        return 2

    if not CONTRACT.exists():
        return fail(f"contract not found: {CONTRACT}")

    raw = CONTRACT.read_bytes()
    text = raw.decode("utf-8")
    if "!!python" in text:
        return fail("file contains python-specific YAML tags (regenerate it as plain YAML)")
    if "\ufffd" in text:
        return fail("file contains U+FFFD replacement characters (encoding was mangled)")

    document = yaml.safe_load(io.StringIO(text))
    if not isinstance(document, dict):
        return fail("top-level value is not a mapping")

    try:
        validate(document)
    except Exception as error:  # noqa: BLE001 - the validator signals with many exception types
        return fail(str(error).replace("\n", " "))

    problems: list[str] = []
    paths = document.get("paths") or {}
    operations = [method for item in paths.values() for method in item if method in HTTP_METHODS]
    if len(operations) != EXPECTED_OPERATIONS:
        problems.append(f"expected {EXPECTED_OPERATIONS} operations, found {len(operations)}")
    if not str(document.get("openapi", "")).startswith("3.0"):
        problems.append(f"openapi version is {document.get('openapi')!r}, expected 3.0.x")

    schemas = (document.get("components") or {}).get("schemas") or {}
    # Transport-layer schemas every endpoint depends on (D-M1-23/24); a rename here breaks the Vue adapter.
    for required in (
        "ApiEnvelopeBase",
        "ErrorResponse",
        "ErrorDetails",
        "FieldError",
        "ErrorKey",
        "PageMeta",
        "NullEnvelope",
    ):
        if required not in schemas:
            problems.append(f"components.schemas.{required} is missing")

    error_key_schema = schemas.get("ErrorKey") or {}
    declared = error_key_schema.get("enum") or []
    if declared != EXPECTED_ERROR_KEYS:
        missing = [key for key in EXPECTED_ERROR_KEYS if key not in declared]
        extra = [key for key in declared if key not in EXPECTED_ERROR_KEYS]
        problems.append(
            f"ErrorKey enum differs from the frozen {len(EXPECTED_ERROR_KEYS)} (missing={missing}, extra={extra}, "
            f"order_matches={not missing and not extra})"
        )

    if problems:
        print("INVALID: semantic checks failed")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    print("VALID: OpenAPI 3.0 document accepted by openapi-spec-validator")
    print(f"  file            {CONTRACT.name} ({len(raw)} bytes, utf-8)")
    print(f"  paths           {len(paths)}")
    print(f"  operations      {len(operations)}")
    print(f"  schemas         {len(schemas)}")
    print(f"  error keys      {len(declared)} (frozen set, in order)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
