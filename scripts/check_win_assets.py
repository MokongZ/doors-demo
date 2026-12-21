#!/usr/bin/env python3
"""Windows 侧资产编码/行尾体检。

为什么需要它：DXL 脚本必须以 GBK 存、批处理必须纯 ASCII、PowerShell 必须带 UTF-8 BOM，
而且三者都必须 CRLF。这些约束**违反时不会报错**，只会表现为
「DOORS 读不出模块」或「cmd 把标签解析错」。真机联调期间就发生过一次批量事故：
某次编辑器操作把 11 个文件在一个瞬间改成了 UTF-8+LF，`.dxl` 里的中文全部变成 U+FFFD
（有损、不可逆），而直到测试报 MalformedInputException 才被发现。

所以把这份约定做成可执行的检查，而不是只写在 README 里。

用法：
    python3 scripts/check_win_assets.py          # 检查（发现即非 0 退出）
    python3 scripts/check_win_assets.py --fix    # 就地修正行尾（编码损坏不可自动修）
"""

from __future__ import annotations

import argparse
import pathlib
import sys

REPO = pathlib.Path(__file__).resolve().parent.parent

# 检查范围：(路径 glob, 期望规则)
#   dxl  -> GBK, 无 U+FFFD, CRLF
#   bat  -> 纯 ASCII, CRLF
#   ps1  -> UTF-8 带 BOM, CRLF
#   txt  -> GBK 或 ASCII, 无 U+FFFD, CRLF
#   sh   -> 必须 LF（与上面相反）
SCOPES = [
    ("src/main/resources/dxl/**/*.dxl", "dxl"),
    ("src/main/resources/dxl/**/*.bat", "bat"),
    ("src/main/resources/dxl/**/*.ps1", "ps1"),
    ("src/main/resources/dxl/**/*.txt", "txt"),
    ("src/test/resources/fixtures/doors/*.txt", "txt"),
    ("samples/snapshot_synthetic/*.txt", "txt"),
    ("deploy/**/*.bat", "bat"),
    ("deploy/**/*.ps1", "ps1"),
    ("deploy/**/*.txt", "txt"),
    ("deploy/**/*.yml", "utf8"),  # YAML 允许非 ASCII，但仍要求 CRLF
    # Unix 侧脚本：必须是 LF（CRLF 会让 shebang 变成 "#!/usr/bin/env bash\r"，
    # 报 bad interpreter；而且 Windows 侧的 CRLF 规则绝不能漏到这些文件上）
    ("deploy/**/*.sh", "sh"),
]

BOM = b"\xef\xbb\xbf"
REPLACEMENT = "\ufffd"


def check(path: pathlib.Path, kind: str) -> list[str]:
    """返回该文件的问题列表（空 = 通过）"""
    problems: list[str] = []
    raw = path.read_bytes()
    rel = path.relative_to(REPO)

    # ---- 行尾 ----
    crlf = raw.count(b"\r\n")
    bare_lf = raw.count(b"\n") - crlf
    if kind == "sh":
        if crlf > 0:
            problems.append(f"含 {crlf} 个 CRLF（Unix 脚本必须 LF，否则 shebang 报 bad interpreter）")
        return problems
    if bare_lf > 0:
        problems.append(f"行尾含 {bare_lf} 个裸 LF（Windows 侧资产必须 CRLF）")

    # ---- 编码 ----
    if kind == "bat":
        try:
            raw.decode("ascii")
        except UnicodeDecodeError as e:
            problems.append(f"非纯 ASCII（cmd 会乱码）：字节 {e.start} —— {e.reason}")
        return problems

    if kind == "ps1":
        if not raw.startswith(BOM):
            problems.append("缺少 UTF-8 BOM（PowerShell 5.1 会按 ANSI 读，中文注释变乱码）")
        text = raw[3:].decode("utf-8", errors="replace")
    elif kind == "dxl":
        try:
            text = raw.decode("gbk")
        except UnicodeDecodeError as e:
            problems.append(f"无法按 GBK 解码（DOORS 按 ANSI 读脚本）：字节 {e.start} —— {e.reason}")
            return problems
    else:  # txt / utf8
        for enc in ("gbk", "utf-8"):
            try:
                text = raw.decode(enc)
                break
            except UnicodeDecodeError:
                text = None
        if text is None:
            problems.append("既不是 GBK 也不是 UTF-8")
            return problems

    if REPLACEMENT in text:
        n = text.count(REPLACEMENT)
        problems.append(
            f"含 {n} 个 U+FFFD 替换字符 —— 编码已被有损破坏（通常是编辑器按 UTF-8 另存了 GBK 文件）"
        )
    return problems


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--fix", action="store_true", help="就地修正行尾（仅 CRLF/LF，不动编码）")
    args = ap.parse_args()

    checked = 0
    failed = 0
    for pattern, kind in SCOPES:
        for path in sorted(REPO.glob(pattern)):
            if not path.is_file():
                continue
            checked += 1
            problems = check(path, kind)
            if not problems:
                continue
            if args.fix:
                # 只修行尾：把裸 LF 补成 CRLF；编码问题无法自动修（有损）
                raw = path.read_bytes()
                fixed = raw.replace(b"\r\n", b"\n").replace(b"\n", b"\r\n")
                if fixed != raw:
                    path.write_bytes(fixed)
                    problems = [p for p in problems if "行尾" not in p]
                    print(f"  [fix] {path.relative_to(REPO)} 行尾已改为 CRLF")
            if problems:
                failed += 1
                print(f"  [FAIL] {path.relative_to(REPO)}")
                for p in problems:
                    print(f"         - {p}")

    print(f"\n  检查 {checked} 个文件，失败 {failed} 个")
    if failed and not args.fix:
        print("  提示：行尾问题可 `--fix` 修正；编码损坏不可逆，需从原始来源重新导出。")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
