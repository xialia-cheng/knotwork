# SerpApi web-search workflow

Import `serpapi-web-search.json` as a pipeline. The workflow uses the existing INPUT, TOOL and OUTPUT nodes. Enter a search phrase and confirm the query shown on the approval card. The workflow passes the upstream query directly. It needs no model and sends no chat history or memory.

In Tools, add an MCP server at `https://mcp.serpapi.com/mcp` with Streamable HTTP and Bearer authentication. Enter credentials for your authorized SerpApi account in the authentication field. The existing MCP settings keep the token in encrypted local storage.

The tool returns JSON with `source` and a `results` array. Each citation contains a title, URL and summary. A missing configuration, disabled search, unavailable service or invalid response adds an `error` field. The source is always SerpApi. Sub-pipelines keep receiving the structured JSON, while the root chat `OUTPUT` formats valid HTTP(S) citations as standalone clickable links. The Wikipedia search tool retains its existing behavior.

The candidate uses one search source. Any future switch to another company requires explicit approval to share the query and confirmation that the service permits this application. [SerpApi MCP documentation](https://serpapi.com/integrations/mcp)
