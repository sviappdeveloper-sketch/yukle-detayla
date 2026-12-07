# Architecture — Yükle Detayla

> Owned by the architect (Claude). Implementers (Gemini / Jules) read this, but do not edit it.
> Detailed history and current state: `CLAUDE.md` (Turkish).

## Purpose
Turn study PDFs into summaries and quizzes.

## Platforms and technology
- Single-file web UI in Android (Java) and iOS (Swift) WebViews.
- Firebase (Auth, Crashlytics), AdMob (real ad IDs).
- AI backend on a Cloudflare Worker with per-user daily limits.

## Repository layout
- `app/` Android app incl. web UI in assets.
- `ios/` iOS app.
- `tool/` tests and store scripts.
- `app-store/` store material.

## Data and backend
- Reminder settings in web `META.plan`, daily counters in `META.stats`.
- AI calls go through the worker; never call AI providers directly from the app or embed keys.

## Build and release
- `android-apk.yml` (APK + AAB), `testflight.yml`, `appstore.yml`, `appstore-gonder.yml`, all manual. Play upload via shared `play-yukle.yml` in `hafiz-kardesim`.

## Product requirements (must not regress)
- Back button: on main menu / login ask to exit; elsewhere go back one step.
- Reminders keep working after reboot (Android) and on iOS.

## Decisions
- One web UI shared by both platforms through an identical bridge API.

## Workflow: architect → implementer
1. The owner tells Claude what they want (in Turkish).
2. Claude updates this file if the design changes and opens small GitHub issues labelled `gemini-task` (in English).
3. The owner asks Jules / Gemini to implement an issue. The implementer works on a `gemini/...` branch and opens a pull request.
4. Claude reviews the PR against the issue, `AGENTS.md` and this file. The owner merges only after review.
5. Merging to `main` may start builds or store uploads (see "Build and release"); version bumps and releases are done deliberately, not inside feature PRs.
