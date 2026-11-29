#!/usr/bin/env bash
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"
if ! git -C vendor/androidx rev-parse --show-prefix 2>/dev/null | grep -qx ''; then
    branch=$(git config --file .gitmodules --get submodule.androidx.branch)
    url=$(git config --file .gitmodules --get submodule.androidx.url)
    git clone --depth=1 --filter=blob:none --sparse --branch "$branch" "$url" vendor/androidx
fi

git -C vendor/androidx sparse-checkout set \
    androidx-settings-plugins buildSrc gradle lint-checks placeholder development \
    compose/animation compose/benchmark-utils compose/foundation compose/integration-tests \
    compose/lint compose/material compose/material3 compose/runtime compose/test-utils compose/ui \
    annotation appcompat benchmark binarycompatibilityvalidator constraintlayout \
    glance/glance-appwidget/glance-layout-generator inspection kruth lifecycle navigation \
    navigation3 paging profileinstaller room3/room3-gradle-plugin stableaidl startup test \
    testutils tracing window
git submodule update --init --filter=blob:none vendor/androidx
