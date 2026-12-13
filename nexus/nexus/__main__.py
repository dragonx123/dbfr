"""python -m nexus ask "..." | chat | show | talk | wakeword FILE.onnx | serve | version"""
import os
import socket
import sys
from pathlib import Path

from . import VERSION


def socket_path() -> str:
    return str(Path(os.environ.get("XDG_RUNTIME_DIR") or f"/run/user/{os.getuid()}") / "nexus.sock")


def _answer(a, text: str) -> None:
    r = a.ask(text)
    print(r.text)
    if r.pending:
        print(a.confirm(input("yes/no> ").strip().lower() in ("y", "yes")).text)


def main(argv: list[str]) -> int:
    cmd = argv[0] if argv else "chat"
    if cmd == "version":
        print(VERSION)
        return 0
    if cmd == "wakeword" and len(argv) == 2:
        from .voice import VoiceError, add_wake_word
        try:
            print(add_wake_word(argv[1]))
        except VoiceError as e:
            print(e)
            return 1
        return 0
    if cmd in ("show", "talk"):
        try:
            with socket.socket(socket.AF_UNIX) as s:
                s.connect(socket_path())
                s.sendall(cmd.encode() + b"\n")
        except OSError:
            print("Nexus isn't running: systemctl --user start nexus")
            return 1
        return 0
    if cmd == "serve":
        from .popup import main as popup_main
        return popup_main()
    from .assistant import Assistant
    a = Assistant()
    if cmd == "ask" and len(argv) > 1:
        _answer(a, " ".join(argv[1:]))
        return 0
    if cmd == "chat":
        try:
            while True:
                text = input("you> ").strip()
                if text:
                    _answer(a, text)
        except (EOFError, KeyboardInterrupt):
            print()
            return 0
    print(__doc__)
    return 64


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
