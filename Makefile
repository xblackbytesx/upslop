# SPDX-License-Identifier: AGPL-3.0-or-later
# Copyright (C) 2026 xblackbytesx

# UpSlop. Everything runs in Docker; no host toolchain needed.
#
#   make test         unit tests (reddit + app, Robolectric included)
#   make release      the APK to use: optimized, signed with your release key
#                     -> build-output/upslop-release.apk (run make keystore once first)
#   make build        debug APK for development only (slow: debuggable, no R8)
#                     -> build-output/upslop-debug.apk, id com.xblackbytesx.upslop.debug
#   make lint         Android lint
#   make screenshots  render the screens against a fake Reddit -> build-output/screenshots/
#   make keystore     create the release signing key (once; see CONTRIBUTING.md)
#   make install      adb install the release APK on the connected phone

COMPOSE = docker compose -f docker/docker-compose.yml

.PHONY: test build release lint screenshots keystore install

test:
	$(COMPOSE) run --rm --build test

build:
	$(COMPOSE) run --rm --build build

release:
	$(COMPOSE) run --rm --build build-release

lint:
	$(COMPOSE) run --rm --build lint

screenshots:
	$(COMPOSE) run --rm --build screenshots

keystore:
	$(COMPOSE) run --rm --build keystore

install:
	adb install -r build-output/upslop-release.apk
