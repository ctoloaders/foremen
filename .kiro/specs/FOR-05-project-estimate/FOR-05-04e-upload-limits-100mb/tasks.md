# Implementation Plan: Upload limits 100 MB (FOR-05-04e)

## Background

Prod rejects larger uploads: nginx `client_max_body_size 50m`, Spring multipart 50 MB per file, rooms-import and
estimate-AI limits 50 MB on the backend and 20 MB in the frontend, room media 20 MB, documents and invoices smaller.
Target: 100 MB per uploaded file everywhere a user uploads a document, and the AI estimate creation must accept
files up to 100 MB too.

## Tasks

- [x] 1. Raise the upload limits to 100 MB in every layer
  - [x] 1.1 Backend, nginx and frontend limits
    - nginx `foremen-frontend/nginx.conf` `/api/` block: `client_max_body_size 100m` (and a request timeout that
      fits a 100 MB upload). Spring `spring.servlet.multipart.max-file-size` 100MB and a `max-request-size` that
      fits several files. `foremen.rooms-import.limits.max-file-size` (also used by estimate AI through
      `RoomsImportUploadValidator`) 100MB, `foremen.room-media`, `DocumentMediaService.MAX_SIZE_BYTES`, invoice
      upload limits, gdrive `max-file-size`: 100 MB. Keep tiny-picture limits (material image storage 5 MB,
      goods-receipt photos 5 MB) unchanged. Frontend constants `IMPORT_MAX_SIZE_MB`, `MEDIA_MAX_SIZE_MB`,
      `INVOICE_MAX_BYTES` and other client-side checks, with their i18n hints.
    - Tests: validators accept 100 MB and reject 100 MB + 1 byte; frontend validate tests updated.
    - _Requirements: upload limits_
  - [x] 1.2 Estimate AI and rooms import accept files up to 100 MB end to end
    - Verify the whole path of "Create estimate with AI" (`GenerateRoomsDialog`, the estimate-AI upload endpoint,
      `RoomsImportUploadValidator`, extractors, `GenAiPlanJsonTransport` and `GenAiJsonTransport`): a single
      file of 100 MB must pass validation and reach the model.
    - Gemini Developer API takes inline payloads up to 100 MB (50 MB for PDF), Vertex only 20 MB, and base64
      adds about 33 percent. For files above the inline limit use the Gemini Files API (upload from a temp file,
      reference by URI) or reject early with a clear localized error.
    - Memory: the prod backend has a 1.6 GB cap. Do not hold several 100 MB files as byte arrays: stream to temp
      files, delete them afterwards, bound the total bytes per job and report a localized error.
    - Tests: validator and transport tests for a 100 MB file, a PDF above 50 MB, too many total bytes.
    - _Requirements: FOR-05-04 (estimate AI)_
- [x] 2. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (API tests
    against the Dockerized app: uploads of 50 MB, 100 MB and 100 MB + 1 byte for rooms import, AI estimate,
    media, documents and invoices; nginx and Spring errors; MD report template).
  - _Requirements: upload limits_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2"] },
    { "id": 2, "tasks": ["2"] }
  ]
}
```
