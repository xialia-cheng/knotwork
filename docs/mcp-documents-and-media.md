# Document, Presentation & Media Workflows

Zhiwen combines **zero-dependency offline reading** for common Office files
with **self-hosted MCP (Model Context Protocol) servers** for heavier tasks such
as editing spreadsheets, converting PDFs, generating slide decks, or fetching
video transcripts.

---

## 1. Built-in offline Office reading (`.docx`, `.xlsx`, `.pptx`)

The built-in `read_file` tool automatically extracts plain text from OOXML
documents inside the agent workspace — with **no third-party native binaries, no
runtime downloads, and zero network egress**:

1. Open **More → Files → Import** and import a `.docx`, `.xlsx`, or `.pptx`
   file into the workspace.
2. Ask the agent (or a pipeline node with `read_file` enabled) to inspect or
   summarize the file by path.
3. For long documents, `read_file` pages deterministically using UTF-8 byte
   `offset` and `limit` arguments just like a plain text file.

### What is extracted per format

- **Word (`.docx`)**: Document body paragraphs, headers, footers, footnotes, and
  endnotes; tables formatted with ` | ` column separators. Deleted track-change
  runs (`w:del`), moved-from fragments, field instructions (`w:instrText`), and
  alternate-content fallbacks are skipped so obsolete XML does not leak into the
  prompt.
- **Excel (`.xlsx`)**: Worksheets emitted in workbook order as
  `## Sheet: <name>`, with tab-separated columns resolved across
  `xl/sharedStrings.xml`, inline strings, booleans, numbers, and cached formula
  values.
- **PowerPoint (`.pptx`)**: Slides emitted in presentation order as
  `## Slide N`, including slide text, table cells, and linked speaker notes
  while skipping slide-number placeholders.

### Built-in boundaries & non-goals

- **Read-only text extraction**: `read_file` cannot create or modify Office
  files, and the **Files** screen's inline preview only displays plain UTF-8 text.
- **Bounded memory & security**: Compressed files larger than **16 MiB**,
  individual XML parts over **4 MiB** decompressed, archives exceeding **16 MiB**
  total decompressed XML or **512** entries, and XML DOCTYPE / external entity
  declarations are rejected safely.
- **Unsupported locally**: Legacy binary Office formats (`.doc`, `.xls`,
  `.ppt`), password-protected/encrypted files, OCR over embedded images/charts,
  and PDF files are out of scope on device; pair Zhiwen with a self-hosted MCP
  server below when you need them.

---

## 2. Connecting self-hosted MCP servers from Android

Zhiwen connects to MCP servers over **Streamable HTTP** or **SSE** only (Android
apps cannot spawn arbitrary desktop `stdio` server subprocesses). Every call
runs under the runtime limits described in [User Guide § Tools and MCP](user-guide.md#tools-and-mcp):

- **30 seconds** connect/handshake timeout (`connecting…` fails fast instead of
  hanging).
- **60 seconds** hard deadline per tool call.
- **256 tools / ~256 KB** catalogue cap per server (trim oversized tool sets on
  the server side so the agent's system prompt stays compact).
- **1,024 KB** max response payload (truncated further to **Single read budget**
  when fed to a local LiteRT-LM model).

### Transport & credential hygiene

- Expose servers over **HTTPS** behind a reverse proxy (Caddy, Nginx, Traefik)
  or inside a **Tailscale** tailnet — plain HTTP is suitable only for trusted
  local/LAN addresses.
- Pass authentication tokens in the **Authorization** request header inside
  **Tools → Add MCP server** (for example `Authorization: Bearer <token>`). Never
  embed tokens inside the URL query string or userinfo (`https://user:pass@...`),
  which Zhiwen explicitly rejects.

---

## 3. Spreadsheet creation & formulas (`excel-mcp-server`)

Use [`haris-musa/excel-mcp-server`](https://github.com/haris-musa/excel-mcp-server)
when workflows need to create workbooks, modify cells, write Excel formulas, or
inspect formatting beyond read-only text.

- Run in Streamable HTTP transport (`FASTMCP_PORT` behind a reverse proxy with
  Bearer authentication).
- Restrict exported tools if your server version supports tool filtering, or
  disable rarely used tools inside Zhiwen's **Tools** screen so the model sees
  only the needed read/write/formula actions.
- Set workbook-mutating tools (`write_*`, `delete_*`, formatting changes) to
  **Confirm** or **Destructive** risk on the **Tools** screen.

```bash
# Example container on localhost; publish only through an authenticated TLS reverse proxy.
docker run -d --name excel-mcp \
  -p 127.0.0.1:8017:8017 \
  -v /srv/zhiwen-docs:/data \
  -e EXCEL_FILES_PATH=/data \
  ghcr.io/haris-musa/excel-mcp-server:latest \
  streamable-http
```

Connect in Zhiwen at `https://your-host.example/excel/mcp` (**Streamable HTTP**)
with header `Authorization: Bearer <your-proxy-token>`.

---

## 4. Universal document & PDF to Markdown (`markitdown-mcp`)

Use [`microsoft/markitdown-mcp`](https://github.com/microsoft/markitdown) to
convert PDFs, complex documents, HTML pages, archives, or audio metadata on your
own workstation or home server into compact Markdown.

```bash
pip install markitdown-mcp
markitdown-mcp --http --host 127.0.0.1 --port 3001
```

- Place the endpoint (`http://127.0.0.1:3001/mcp`) behind an authenticated
  reverse proxy (Caddy/Nginx + Bearer token) or Tailscale Serve, and connect
  with **Streamable HTTP**.
- Because PDF extraction returns text directly in the MCP response, keep large
  multi-hundred-page conversions split by page range or summarized server-side
  so output fits cleanly inside the **1,024 KB** tool response limit (and
  *Single read budget* for on-device models).

---

## 5. Slide deck generation (`presenton`) — async polling pattern

Self-hosted presentation generators such as [Presenton](https://github.com/presenton/presenton)
publish a Streamable HTTP `/mcp` endpoint inside trusted LAN / Tailscale
deployments. Generating a full slide deck (outline, layout synthesis, and slide
images) frequently takes **longer than 60 seconds**, which would trip Zhiwen's
hard per-tool-call timeout if handled inside a single blocking call.

Follow an **async job pattern** on your MCP server or lightweight wrapper:

1. `create_presentation_job(topic, slides, theme)` starts background generation
   and returns `{ "job_id": "...", "status": "queued" }` immediately (< 5s).
2. `get_presentation_status(job_id)` polls progress and returns the finished
   download URL or Markdown summary (< 2s per poll).

Each MCP call completes comfortably under the 60-second deadline while your
Zhiwen pipeline loop (or chat follow-up) waits for completion without blocking
other chats.

---

## 6. Video captions & transcripts (`youtube-transcript-mcp`)

To summarize talks or tutorials without downloading video binaries onto Android,
host an HTTP/SSE transcript MCP server such as
[`ergut/youtube-transcript-mcp`](https://github.com/ergut/youtube-transcript-mcp)
(or wrap `youtube-transcript-api` behind FastMCP HTTP + Bearer auth) and retrieve
the subtitle text by URL.

> **Privacy notice:** Sending a YouTube link to a transcript MCP server sends
> the video URL/ID to your MCP host and queries YouTube/caption endpoints over the
> network. Avoid passing private, confidential, or unlisted internal links unless
> you control both the server and network egress.
