# Bug report: FOR-02-02-app-shell

Screen: the root sidebar (`src/config/navigation.ts`, settings section). There is no AI settings route yet.

This round is feature-sized. It adds a managed entity, a Liquibase seed, an ABAC resource, a new admin screen, and a rule that later AI features must register there. It is recorded here so the request is not dropped. The shell only owns the menu item. The config store and the editor are a new capability and fit a spec of their own better than a bugfix.

## Round 1 (2026-11-30)

- [x] 1. Add a root-menu item "Настройки ИИ"
  - Triage: observed — the settings section has only Appearance (`/settings/appearance`). Expected — a sibling item "Настройки ИИ" (PL and RU) that opens the AI settings screen. Visible to ADMIN. Layer: frontend. Suspect: `src/config/navigation.ts`, router, `pl.json` / `ru.json`.
  - _Requirements: FOR-02-02 navigation config; FOR-02-08 settings section_
  - _Depends on: 2_
- [x] 2. Show every AI feature, stored in a new backend config entity, and require later AI features to register there
  - Triage: observed — each Gemini caller reads its model from `application.yml` and keeps its instruction in code. There is no list. Expected — one entity, served by the backend, with one row per feature. The screen lists them. A project rule says a new AI feature must add a row and read its model and instruction from that store. Seed the callers that exist today: invoice OCR, rooms import, estimate plan, estimate chat, dashboard widget draft, message translation, bank-transaction classifier, material analog search. Layer: backend and a steering rule. Suspect: a new changeset, a new resource `AI_SETTINGS`, `GeminiClientFactory` callers.
  - This is the feature-sized leaf: new table, ADMIN grant, `@PermissionResource`, and the entity-creation checklist.
  - _Requirements: none in FOR-02-02; new_
  - _Depends on: none_
- [x] 3. Each feature has a Gemini model picker
  - Triage: observed — the model is an env default (`gemini-3.8-flash`, analog search falls back to `gemini-2.5-flash`). Expected — each row has a select of Gemini models. Saving it is what that feature calls next. The yaml value stays the seed, not a second source of truth after the row exists. Layer: both. Suspect: the new settings screen and the call sites that currently read `*.model()`.
  - _Requirements: none in FOR-02-02; new_
  - _Depends on: 2_
- [x] 4. Each feature's AI instruction can be viewed, tested when the call is text-only, and saved
  - Triage: observed — instructions are constants (for example the bank classifier `INSTRUCTIONS`). Expected — the screen shows the instruction, saves an edit, and offers a test where the feature already accepts text (translation, bank classification, estimate chat). OCR, rooms import, and analog search need a file or a product page, so their test control stays disabled with a short reason. Layer: both. Suspect: the new screen and the same call sites as leaf 3.
  - _Requirements: none in FOR-02-02; new_
  - _Depends on: 2_
- [x] V1. Validate Round 1 in the browser
  - Open the root menu, open "Настройки ИИ", confirm the seeded features, change one model and one instruction, save, and run a text test where the feature allows it.
  - _Depends on: 1, 2, 3, 4_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 2 — the entity, the seed, the resource, and the rule. Nothing else can start first.
- **Wave 2:** 1, 3, 4 — the menu item, the model picker, and the instruction editor. They share the new screen, so they are one change, not three parallel edits.
- **Wave 3:** V1 — browser validation.

## Round 1 — validation results

Checked at `http://localhost:3000/settings/ai` as ADMIN.

- The settings section shows **Ustawienia AI** next to Appearance.
- The page lists eight features: receipt OCR, rooms import, estimate plan, estimate chat, analog search, widget draft, message translation, bank classification.
- OCR shows the line-parse instruction and says a text test is not available. Translation shows a sample box and **Wyślij test**.
- Saving translation as `gemini-2.5-flash` with a custom instruction wrote that row. That model is rejected by the current Gemini API, so the picker now offers `gemini-3.8-flash`, `gemini-3.7-flash`, `gemini-3.5-flash`, and `gemini-flash-latest`. The temporary translation row was cleared.
- A text test of translation with the default model returned `Good morning` for `Dzień dobry`.
