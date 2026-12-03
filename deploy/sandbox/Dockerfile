FROM node:20-bookworm-slim

ENV DEBIAN_FRONTEND=noninteractive

RUN apt-get update && apt-get install -y --no-install-recommends \
    git \
    python3 \
    python3-pip \
    python3-venv \
    curl \
    ca-certificates \
    bash \
    jq \
    && rm -rf /var/lib/apt/lists/*

# Install Claude Code CLI globally
RUN npm install -g @anthropic-ai/claude-code && npm cache clean --force

# Create non-root user for safe coding sandbox execution
RUN useradd -m -s /bin/bash agent && \
    mkdir -p /workspace && \
    chown -R agent:agent /workspace

USER agent
WORKDIR /workspace

# Configure git identity inside sandbox
RUN git config --global user.name "AgentFlow Bot" && \
    git config --global user.email "bot@agentflow.local" && \
    git config --global --add safe.directory /workspace

ENTRYPOINT ["/bin/bash", "-c"]
