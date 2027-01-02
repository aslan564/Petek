# ADR-0017: A copy of the browser in which buttons are pressed has one way out, and it can be shut

**Status:** Proposed (part of 0.12.3, waits for the owner's merge)
**Date:** 2026-12-30
**Deciders:** Aslan (owner)

## Context
`control_checks` presses the buttons of a page to find those that do nothing. Words that delete, sign out or give
something back are not pressed at all (`ControlWords`), but no list of words is complete, and "Pay" is pressed. So a press
must not reach the site, and it must not cost the tester their sign-in. Playwright's routes
stop what a page asks for, but they do not see everything a browser sends: a WebSocket of a worker, a page loaded
ahead (speculation rules), a message sent as the page goes (`sendBeacon`, `keepalive`, `fetchLater`). Tried with
routes alone, three of seventeen ways got out.

## Decision
- Every try happens in a new browser context with the tester's cookies and storage, thrown away afterwards. (To see whether
  a silent button was the choice already made, the one beside it is pressed first in the same copy.)
- That context reaches the network through a small SOCKS5 proxy of its own on the loopback address (`OnlyWayOut`),
  which passes bytes on and reads none. Before the first press it is shut: nothing can leave, whoever sends it.
- While the page opens the door is open, so routes stop what would write (`HeldWrites`), and calls and workers the page
  opens by itself are refused; a page that needs one of them is not judged. A window it opens by itself is stopped as
  every browser does. A WebSocket can be made and never gets through, so the page's script runs on; a silent button is
  not judged there, since what it says through a socket nobody hears.
- The pointer moves and the page is scrolled to the button before the door is shut: many pages load their scripts only
  then. A script asked for later makes silence prove nothing.
- Behind the door the way is the tester's own proxy, else the machine's, else none (`ProxiedSockets`), written with
  the JDK alone (rule 11: no new library).

## Consequences
- The promise "nothing a press causes reaches the site" rests on one place and is tested with every way known. It holds
  from the first press on. While the page opens, the routes keep it, with these gaps (`docs/TECH_DEBT.md`): a message sent as the page leaves by
  itself, pages it loads ahead, a `GET` that changes something, and a `POST` that saves what reads like a question
  (`HeldWrites.isQuestion`). Each of them the tester's own page has sent before by being opened.
- Chromium speaks no password to a SOCKS proxy: while a copy is open and not yet shut, another user of the same machine
  could go out through it. It listens on loopback only and closes with the copy or the session (`docs/TECH_DEBT.md`).
- Behind a company proxy plain `http` sites are reached by `CONNECT`, which some proxies refuse; such a page is not judged.
