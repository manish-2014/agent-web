# agent-web

FIXME

## Prerequisites

You will need [Leiningen][] 2.0.0 or above installed.

[leiningen]: https://github.com/technomancy/leiningen

## Running

To start a web server for the application, run:

    lein ring server

## Packaging for LXC / bare VM

This app expects `config.yaml` to be available via the `MCP_CONFIG` env var (or in the working directory).
Both the DB tier and LLM config loaders read from the same file.

1) Build the uberjar:

    lein uberjar

2) Create a config file on the target host (example in `config/config.example.yaml`).
   You can start with:

    cp config/config.example.yaml /etc/agent-web/config.yaml
3) Run the jar:

    MCP_CONFIG=/etc/agent-web/config.yaml \
    AGENT_WEB_BIND=0.0.0.0 \
    AGENT_WEB_PORT=8061 \
    java -jar target/agent-web-standalone.jar

Optional wrapper script:
- `bin/agent-web` uses `MCP_CONFIG` if set, otherwise `config/config.yaml`.
- Set `JAVA_OPTS` for JVM tuning (heap, GC, etc.).

## License

Copyright © 2025 FIXME
