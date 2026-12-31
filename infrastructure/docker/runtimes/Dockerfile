FROM ubuntu@sha256:541f4bc68ba6724c7bbf055e3f8e9fd1be134f690a5521a22e7904249ed82f09 AS base
ENV LANG=C.UTF-8 LC_ALL=C.UTF-8 TZ=UTC
RUN apt-get update
WORKDIR /work

FROM base AS gcc
RUN apt-get install -y --no-install-recommends g++-13 libc6-dev && rm -rf /var/lib/apt/lists/*
USER 65534:65534

FROM base AS java
RUN DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends openjdk-21-jdk-headless && rm -rf /var/lib/apt/lists/*
USER 65534:65534

FROM base AS python
RUN apt-get install -y --no-install-recommends python3.12 && rm -rf /var/lib/apt/lists/*
USER 65534:65534
