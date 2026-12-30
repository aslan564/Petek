# ADR-0017: A copy of the browser in which buttons are pressed has one way out, and it can be shut

**Status:** Proposed (part of 0.12.3, waits for the owner's merge)
**Date:** 2026-12-30
**Deciders:** Aslan (owner)

## Context
`control_checks` presses every button of a page to find those that do nothing. "Pay", "Delete" and "Sign out" are
among them, so a press must not reach the site, and it must not cost the tester their sign-in. Playwright's routes
stop what a page asks for, but they do not see everything a browser sends: a WebSocket of a worker, a page loaded
ahead (speculation rules), a message sent as the page goes (`sendBeacon`, `keepalive`, `fetchLater`). Tried with
routes alone, three of seventeen ways got out.

## Decision
- Every press happens in a new browser context with the tester's cookies and storage, thrown away afterwards.
- That context reaches the network through a small SOCKS5 proxy of its own on the loopback address (`OnlyWayOut`),
  which passes bytes on and reads none. Before the first press it is shut: nothing can leave, whoever sends it.
- While the page opens the door is open, so routes stop what would write (`HeldWrites`), and calls, workers and windows
  the page opens by itself are refused; a page that needs one of them is not judged.
- Behind the door the way is the tester's own proxy, else the machine's, else none (`ProxiedSockets`), written with
  the JDK alone (rule 11: no new library).

## Consequences
- The promise "nothing a press causes reaches the site" rests on one place and is tested with every way known.
- Chromium speaks no password to a SOCKS proxy: while a copy is open and not yet shut, another user of the same machine
  could go out through it. It listens on loopback only and closes with the copy or the session (`docs/TECH_DEBT.md`).
- Behind a company proxy plain `http` sites are reached by `CONNECT`, which some proxies refuse; such a page is not judged.
