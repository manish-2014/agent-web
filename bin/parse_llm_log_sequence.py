#!/usr/bin/env python3
"""
Parse agent-web JSON LLM logs and list tool calls in sequence.

Typical usage:
  python3 bin/parse_llm_log_sequence.py --log-dir logs
  python3 bin/parse_llm_log_sequence.py --log-dir logs \
      --prompt-contains "Private Video Streaming"
"""

from __future__ import annotations

import argparse
import datetime as dt
import glob
import json
import os
import re
import sys
from typing import Any, Dict, Iterable, List, Optional, Tuple


def _numeric_prefix(path: str) -> int:
    name = os.path.basename(path)
    match = re.match(r"^(\d+)\.json$", name)
    return int(match.group(1)) if match else sys.maxsize


def _load_json(path: str) -> Optional[Dict[str, Any]]:
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception as exc:
        print(f"[WARN] Failed to parse {path}: {exc}", file=sys.stderr)
        return None


def _extract_user_prompts(messages: Iterable[Dict[str, Any]]) -> List[str]:
    out: List[str] = []
    for msg in messages:
        if msg.get("role") == "user":
            out.append(str(msg.get("content", "")))
    return out


def _extract_response_message(doc: Dict[str, Any]) -> Dict[str, Any]:
    return (
        doc.get("response", {})
        .get("choices", [{}])[0]
        .get("message", {})
    )


def _extract_finish_reason(doc: Dict[str, Any]) -> str:
    return str(
        doc.get("response", {})
        .get("choices", [{}])[0]
        .get("finish_reason", "")
    )


def _extract_usage(doc: Dict[str, Any]) -> Dict[str, Any]:
    return doc.get("response", {}).get("usage", {})


def _extract_created(doc: Dict[str, Any]) -> str:
    created = doc.get("response", {}).get("created")
    if isinstance(created, (int, float)):
        return dt.datetime.utcfromtimestamp(created).isoformat() + "Z"
    return ""


def _parse_tool_args(args_raw: Any) -> Tuple[Dict[str, Any], str]:
    if isinstance(args_raw, dict):
        args = args_raw
        return args, str(args.get("intent", ""))
    if not isinstance(args_raw, str):
        return {}, ""
    try:
        args = json.loads(args_raw)
        if not isinstance(args, dict):
            return {}, ""
        return args, str(args.get("intent", ""))
    except Exception:
        return {}, ""


def _shorten(text: str, max_len: int) -> str:
    text = " ".join(str(text).split())
    if len(text) <= max_len:
        return text
    return text[: max_len - 3] + "..."


_APP_TOOL_INTENT_RE = re.compile(
    r"^(?P<ts>\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2},\d{3}).*?\[TOOL\]\s+(?P<tool>[^\s]+)\s+intent:\s+(?P<intent>.*)$"
)
_APP_TOOL_DONE_RE = re.compile(
    r"^(?P<ts>\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2},\d{3}).*?\[TOOL\]\s+done\s+(?P<tool>[^\s]+)\s*$"
)
_APP_TOOLS_CALL_RE = re.compile(
    r"^(?P<ts>\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2},\d{3}).*?tools/call\s+(?P<tool>[^\s]+)\s+args:\s+(?P<args>.*)$"
)
_APP_INVOKING_TOOL_RE = re.compile(
    r"^(?P<ts>\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2},\d{3}).*?Invoking tool:\s+(?P<tool>[^\s]+)\s+args:\s+(?P<args>.*)$"
)
_APP_INTENT_IN_ARGS_RE = re.compile(r":intent\s+(.+?)(?=,\s*:[A-Za-z_]|}$)")
_APP_TOOL_DECL_RE = re.compile(r":type\s+function,\s+:function\s+\{:name\s+([A-Za-z0-9._-]+)")


def _parse_app_timestamp(raw: str) -> str:
    try:
        parsed = dt.datetime.strptime(raw, "%Y-%m-%dT%H:%M:%S,%f")
        return parsed.isoformat() + "Z"
    except Exception:
        return raw


def _iter_app_log_rows(
    app_log_path: str,
    prompt_contains: Optional[str],
    include_tool_catalog: bool,
) -> Iterable[Dict[str, Any]]:
    if not os.path.exists(app_log_path):
        return

    prompt_filter = (prompt_contains or "").strip().lower()
    pending_by_tool: Dict[str, List[Dict[str, Any]]] = {}
    unmatched_calls: List[Dict[str, Any]] = []
    rows: List[Dict[str, Any]] = []
    raw_lines: List[str] = []
    structured_call_count = 0

    with open(app_log_path, "r", encoding="utf-8", errors="replace") as f:
        for raw_line in f:
            line = raw_line.rstrip("\n")
            raw_lines.append(line)

            m_intent = _APP_TOOL_INTENT_RE.match(line)
            if m_intent:
                tool = m_intent.group("tool")
                entry = {
                    "file": os.path.basename(app_log_path),
                    "source": "application.log",
                    "created_utc": _parse_app_timestamp(m_intent.group("ts")),
                    "finish_reason": "tool_call",
                    "prompt_tokens": "",
                    "completion_tokens": "",
                    "total_tokens": "",
                    "user_prompt": "",
                    "assistant_msg": "",
                    "tool_name": tool,
                    "tool_intent": _shorten(m_intent.group("intent"), 140),
                    "tool_args": "",
                }
                pending_by_tool.setdefault(tool, []).append(entry)
                continue

            m_call = _APP_TOOLS_CALL_RE.match(line)
            if m_call:
                tool = m_call.group("tool")
                args_raw = m_call.group("args").strip()
                queue = pending_by_tool.get(tool) or []
                if queue:
                    entry = queue.pop(0)
                    entry["tool_args"] = args_raw
                    haystack = " ".join(
                        [entry["tool_name"], entry["tool_intent"], entry["tool_args"]]
                    ).lower()
                    if not prompt_filter or prompt_filter in haystack:
                        rows.append(entry)
                    structured_call_count += 1
                else:
                    entry = {
                        "file": os.path.basename(app_log_path),
                        "source": "application.log",
                        "created_utc": _parse_app_timestamp(m_call.group("ts")),
                        "finish_reason": "tool_call",
                        "prompt_tokens": "",
                        "completion_tokens": "",
                        "total_tokens": "",
                        "user_prompt": "",
                        "assistant_msg": "",
                        "tool_name": tool,
                        "tool_intent": "",
                        "tool_args": args_raw,
                    }
                    haystack = " ".join(
                        [entry["tool_name"], entry["tool_intent"], entry["tool_args"]]
                    ).lower()
                    if not prompt_filter or prompt_filter in haystack:
                        unmatched_calls.append(entry)
                    structured_call_count += 1
                continue

            # If we see a done line and still have unmatched pending intent entries,
            # flush one entry so tool calls are still visible even without tools/call args.
            m_done = _APP_TOOL_DONE_RE.match(line)
            if m_done:
                tool = m_done.group("tool")
                queue = pending_by_tool.get(tool) or []
                if queue:
                    entry = queue.pop(0)
                    haystack = " ".join(
                        [entry["tool_name"], entry["tool_intent"], entry["tool_args"]]
                    ).lower()
                    if not prompt_filter or prompt_filter in haystack:
                        rows.append(entry)

    # Flush any remaining intent-only entries.
    for queue in pending_by_tool.values():
        for entry in queue:
            haystack = " ".join(
                [entry["tool_name"], entry["tool_intent"], entry["tool_args"]]
            ).lower()
            if not prompt_filter or prompt_filter in haystack:
                rows.append(entry)

    for entry in unmatched_calls:
        rows.append(entry)

    # Fallback for runs where only provider-level "Invoking tool: ..." lines exist.
    if structured_call_count == 0:
        for line in raw_lines:
            m_invoke = _APP_INVOKING_TOOL_RE.match(line)
            if not m_invoke:
                continue
            tool = m_invoke.group("tool")
            args_raw = m_invoke.group("args").strip()
            intent = ""
            m_intent = _APP_INTENT_IN_ARGS_RE.search(args_raw)
            if m_intent:
                intent = _shorten(m_intent.group(1).strip().strip('"'), 140)
            entry = {
                "file": os.path.basename(app_log_path),
                "source": "application.log",
                "created_utc": _parse_app_timestamp(m_invoke.group("ts")),
                "finish_reason": "tool_call",
                "prompt_tokens": "",
                "completion_tokens": "",
                "total_tokens": "",
                "user_prompt": "",
                "assistant_msg": "",
                "tool_name": tool,
                "tool_intent": intent,
                "tool_args": args_raw,
            }
            haystack = " ".join(
                [entry["tool_name"], entry["tool_intent"], entry["tool_args"]]
            ).lower()
            if not prompt_filter or prompt_filter in haystack:
                rows.append(entry)

    # Optional fallback for tool-catalog dumps in application.log.
    # These are not runtime calls, but they help debug available tool visibility.
    if include_tool_catalog and not rows:
        for line in raw_lines:
            # Fast skip.
            if ":type function, :function {:name " not in line:
                continue
            ts = ""
            ts_m = re.match(r"^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2},\d{3})", line)
            if ts_m:
                ts = _parse_app_timestamp(ts_m.group(1))
            for m_decl in _APP_TOOL_DECL_RE.finditer(line):
                tool = m_decl.group(1)
                entry = {
                    "file": os.path.basename(app_log_path),
                    "source": "application.log",
                    "created_utc": ts,
                    "finish_reason": "tool_catalog",
                    "prompt_tokens": "",
                    "completion_tokens": "",
                    "total_tokens": "",
                    "user_prompt": "",
                    "assistant_msg": "",
                    "tool_name": tool,
                    "tool_intent": "",
                    "tool_args": "",
                }
                haystack = " ".join([entry["tool_name"], entry["tool_intent"]]).lower()
                if not prompt_filter or prompt_filter in haystack:
                    rows.append(entry)

    for row in rows:
        yield row


def _iter_rows(
    docs: List[Tuple[str, Dict[str, Any]]],
    prompt_contains: Optional[str],
    only_with_tool_calls: bool,
) -> Iterable[Dict[str, Any]]:
    step = 0
    prompt_filter = (prompt_contains or "").strip().lower()

    for path, doc in docs:
        req_msgs = doc.get("request", {}).get("messages", [])
        prompts = _extract_user_prompts(req_msgs)
        prompt_match = True
        if prompt_filter:
            prompt_match = any(prompt_filter in p.lower() for p in prompts)
        if not prompt_match:
            continue

        response_msg = _extract_response_message(doc)
        tool_calls = response_msg.get("tool_calls") or []
        if only_with_tool_calls and not tool_calls:
            continue

        assistant_text = str(response_msg.get("content", ""))
        usage = _extract_usage(doc)
        created_utc = _extract_created(doc)
        finish_reason = _extract_finish_reason(doc)
        file_id = os.path.basename(path)
        first_user = prompts[0] if prompts else ""

        if not tool_calls:
            step += 1
            yield {
                "step": step,
                "file": file_id,
                "source": "json",
                "created_utc": created_utc,
                "finish_reason": finish_reason,
                "prompt_tokens": usage.get("prompt_tokens", ""),
                "completion_tokens": usage.get("completion_tokens", ""),
                "total_tokens": usage.get("total_tokens", ""),
                "user_prompt": _shorten(first_user, 140),
                "assistant_msg": _shorten(assistant_text, 140),
                "tool_name": "",
                "tool_intent": "",
                "tool_args": "",
            }
            continue

        for tc in tool_calls:
            fn = tc.get("function", {})
            tool_name = str(fn.get("name", ""))
            raw_args = fn.get("arguments", "")
            args_map, intent = _parse_tool_args(raw_args)

            step += 1
            yield {
                "step": step,
                "file": file_id,
                "source": "json",
                "created_utc": created_utc,
                "finish_reason": finish_reason,
                "prompt_tokens": usage.get("prompt_tokens", ""),
                "completion_tokens": usage.get("completion_tokens", ""),
                "total_tokens": usage.get("total_tokens", ""),
                "user_prompt": _shorten(first_user, 140),
                "assistant_msg": _shorten(assistant_text, 140),
                "tool_name": tool_name,
                "tool_intent": _shorten(intent, 140),
                "tool_args": json.dumps(args_map, ensure_ascii=True),
            }


def _print_rows(rows: List[Dict[str, Any]]) -> None:
    if not rows:
        print("No matching entries found.")
        return

    headers = [
        "step",
        "source",
        "file",
        "created_utc",
        "finish_reason",
        "prompt_tokens",
        "completion_tokens",
        "total_tokens",
        "tool_name",
        "tool_intent",
    ]
    widths = {h: len(h) for h in headers}
    for row in rows:
        for h in headers:
            widths[h] = min(80, max(widths[h], len(str(row.get(h, "")))))

    sep = " | "
    header_line = sep.join(h.ljust(widths[h]) for h in headers)
    bar_line = "-+-".join("-" * widths[h] for h in headers)
    print(header_line)
    print(bar_line)
    for row in rows:
        print(
            sep.join(
                str(row.get(h, ""))[: widths[h]].ljust(widths[h]) for h in headers
            )
        )


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Parse agent-web LLM JSON logs and list tool calls in sequence."
    )
    parser.add_argument(
        "--log-dir",
        default="logs",
        help="Directory containing numeric *.json log files (default: logs)",
    )
    parser.add_argument(
        "--application-log",
        default="",
        help="Path to application.log (default: <log-dir>/application.log)",
    )
    parser.add_argument(
        "--source",
        choices=["auto", "json", "application", "both"],
        default="auto",
        help="Log source to parse (default: auto)",
    )
    parser.add_argument(
        "--include-tool-catalog",
        action=argparse.BooleanOptionalAction,
        default=True,
        help="Include tool-catalog entries from application.log when no runtime tool calls are found (default: true).",
    )
    parser.add_argument(
        "--prompt-contains",
        default="",
        help="Only include entries where request user prompt contains this text",
    )
    parser.add_argument(
        "--include-non-tool",
        action="store_true",
        help="Include entries without tool calls",
    )
    parser.add_argument(
        "--json",
        action="store_true",
        help="Output as JSON lines instead of table",
    )
    parser.add_argument(
        "--limit",
        type=int,
        default=0,
        help="Limit number of output rows (0 = no limit)",
    )
    args = parser.parse_args()

    pattern = os.path.join(args.log_dir, "*.json")
    files = sorted(glob.glob(pattern), key=lambda p: (_numeric_prefix(p), p))
    docs: List[Tuple[str, Dict[str, Any]]] = []
    if args.source in {"auto", "json", "both"}:
        for path in files:
            doc = _load_json(path)
            if doc is not None:
                docs.append((path, doc))

    rows_json: List[Dict[str, Any]] = []
    if args.source in {"auto", "json", "both"}:
        rows_json = list(
            _iter_rows(
                docs,
                prompt_contains=args.prompt_contains,
                only_with_tool_calls=not args.include_non_tool,
            )
        )

    app_log_path = args.application_log or os.path.join(args.log_dir, "application.log")
    rows_app: List[Dict[str, Any]] = []
    if args.source in {"auto", "application", "both"}:
        rows_app = list(
            _iter_app_log_rows(
                app_log_path,
                prompt_contains=args.prompt_contains,
                include_tool_catalog=args.include_tool_catalog,
            )
        )

    if args.source == "json":
        rows = rows_json
    elif args.source == "application":
        rows = rows_app
    elif args.source == "both":
        rows = rows_json + rows_app
    else:  # auto
        rows = rows_app if rows_app else rows_json

    def _sort_key(row: Dict[str, Any]) -> str:
        return str(row.get("created_utc", ""))

    rows = sorted(rows, key=_sort_key)
    for idx, row in enumerate(rows, start=1):
        row["step"] = idx

    if args.limit > 0:
        rows = rows[: args.limit]

    if args.json:
        for row in rows:
            print(json.dumps(row, ensure_ascii=True))
    else:
        _print_rows(rows)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
