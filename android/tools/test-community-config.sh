#!/usr/bin/env sh
set -eu
android_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
test_classes=$(mktemp -d "${TMPDIR:-/tmp}/heart-diary-community-tests.XXXXXX")
trap 'rm -rf "$test_classes"' EXIT HUP INT TERM
java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17 -encoding UTF-8 -d "$test_classes" \
  "$android_dir/buildSrc/src/main/java/cn/heartdiary/buildlogic/CommunityBuildPolicy.java" \
  "$android_dir/app/src/main/java/cn/heartdiary/m1/lab/data/MemberNames.java" \
  "$android_dir/host-tests/community/CommunityPolicyTest.java"
java -cp "$test_classes" CommunityPolicyTest
