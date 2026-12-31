# Notes for Claude

This repo is the user's self-hosted "brain" (`brain/`): a Python server on a UGREEN NAS, a web app, an
Obsidian plugin, and an installer. `byte/` is a separate project: an ESP32-S3 desk cat (see `byte/CLAUDE.md`). `nexus/` is the PC assistant
(see `nexus/CLAUDE.md`). `hiddenshot/` is an offline Android camera app (see `hiddenshot/README.md`). This repo is **public**: never commit IPs, hostnames, tokens or other
personal details.

## How the user works
- **Their PC uses the fish shell** (CachyOS Linux). Every command you give them for the PC must be fish
  syntax: `set -x VAR value` (not `export`), `cmd1; and cmd2`, `(cmd)` (not `$(cmd)`), and no heredocs
  (`<<EOF` doesn't exist in fish; use `printf`, `nano`, or a file instead). Quote paths with spaces.
- Commands on the NAS run over `ssh` in its own shell (`sh`), usually with `sudo`.
- Give short, copy-paste-ready steps, and say which machine each one runs on (PC, NAS, phone).
- Only merge to `main` when the user says "merge it".

## Rules for the brain
- Keep tokens, passwords and API keys out of notes; API keys stay on the NAS and are never given to the AI.
- Never use `tailscale funnel`, and never port-forward Ollama on the router.
- Cloud AI (Claude) only sees normal notes, never local or private ones.

## Code
- Before changing how the brain web app looks, read `brain/DESIGN.md` and follow it.
- Tests: `cd brain && python3 -m pytest -q tests` (they use fake AI/GitHub servers, no network).
- The NAS updates itself from `main` daily (`BRAIN_AUTO_UPDATE`), so anything merged reaches it.
