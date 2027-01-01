# A central RemoteAgent server with Claude Code: phones and PCs connect to it and chat there.
# Build and start it with `docker compose up -d --build`, see the README.
FROM rust:1-bookworm AS build
WORKDIR /src
COPY hub hub
RUN cargo build --release --locked --manifest-path hub/Cargo.toml

FROM node:22-bookworm-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl git openssh-client ripgrep \
 && rm -rf /var/lib/apt/lists/* \
 && npm install -g @anthropic-ai/claude-code \
 && install -d -o node -g node /workspace /home/node/.claude
COPY --from=build /src/hub/target/release/remoteagent /usr/local/bin/remoteagent
# Not root: Claude Code refuses to skip permission checks as root.
USER node
WORKDIR /workspace
# The program was installed as root, so it cannot update itself. Rebuild the image for that.
ENV DISABLE_AUTOUPDATER=1 REMOTEAGENT_WORKSPACE=/workspace
CMD ["remoteagent", "host", "claude"]
