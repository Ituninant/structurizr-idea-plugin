#!/bin/sh
# Headless check of the built plugin in an isolated IDE profile: loads the plugin, opens a copy of the DSL
# repository with the samples of tools/samples next to it, runs the internal diagnostics inspection over
# everything and summarises what it reported.
# usage: tools/verify-plugin.sh <plugin-zip> <repo-with-dsl-files> <sandbox-dir>
# Needs IntelliJ IDEA installed in /Applications; nothing is written to the real IDE profile.
# The exit status is non-zero when a sample check fails, a reference does not resolve, completion disagrees
# with the roles of the words, or a syntax tree breaks.
ZIP="$1"; REPO="$2"; V="$3"
HERE="$(cd "$(dirname "$0")" && pwd)"
IDEA="/Applications/IntelliJ IDEA.app/Contents/MacOS/idea"
NAME="Structurizr"

if [ ! -d "$V/project" ]; then
  mkdir -p "$V/project"
  rsync -a --exclude .git --exclude .idea "$REPO/" "$V/project/"
  printf 'idea.config.path=%s/config\nidea.system.path=%s/system\nidea.log.path=%s/log\n' "$V" "$V" "$V" > "$V/idea.properties"
fi
# The samples carry checks written into the DSL itself; they are replaced on every run.
rm -rf "$V/project/zz-samples"
mkdir -p "$V/project/zz-samples"
cp "$HERE/samples/"*.dsl "$V/project/zz-samples/"
printf '%s\n' "<component name=\"InspectionProjectProfileManager\"><profile version=\"1.0\"><option name=\"myName\" value=\"Verify\" /><inspection_tool class=\"${NAME}Diagnostics\" enabled=\"true\" level=\"WEAK WARNING\" enabled_by_default=\"true\" /></profile></component>" > "$V/profile.xml"
mkdir -p "$V/config/plugins/diagnostics-switch/META-INF" "$V/system" "$V/log" "$V/out" "$V/stage"
printf '%s\n' "<idea-plugin><id>ru.wildberries.intellij.diagnostics</id><name>WBBI diagnostics switch</name><vendor>WBBI</vendor><description>Enables the internal diagnostics of ${NAME} DSL WBBI.</description><depends>com.intellij.modules.platform</depends></idea-plugin>" > "$V/config/plugins/diagnostics-switch/META-INF/plugin.xml"
rm -rf "$V/config/plugins/structurizr-idea-plugin" "$V/out"/* "$V/stage"/* "$V/log/idea.log"
unzip -q "$ZIP" -d "$V/stage"
inner=$(find "$V/stage" -mindepth 1 -maxdepth 1 -type d | head -1)
mv "$inner" "$V/config/plugins/structurizr-idea-plugin"

start=$(date +%s)
IDEA_PROPERTIES="$V/idea.properties" "$IDEA" inspect "$V/project" "$V/profile.xml" "$V/out" -v0 > "$V/run.stdout" 2> "$V/run.stderr"
status=$?
echo "headless run: exit=$status duration=$(( $(date +%s) - start ))s"

echo "--- plugin loading ---"
grep -a -E 'Loaded custom plugins' "$V/log/idea.log" | sed -E 's/^.*AppStarter - //' | cut -c1-300
echo "--- loading problems mentioning our plugin, or missing classes / extension points ---"
grep -a -i -A80 'Problems found loading plugins' "$V/log/idea.log" | grep -i -E 'wildberries|WBBI|nonexistent|not found|cannot load|missing' | sort -u | cut -c1-230 | head -8
echo "   (end)"
echo "--- errors in the IDE log that mention our plugin ---"
grep -a -B2 -A12 'ru.wildberries.intellij.structurizr' "$V/log/idea.log" | grep -a -E 'SEVERE|ERROR|Exception|ru\.wildberries' | cut -c1-240 | head -12
echo "   (end)"

python3 "$HERE/verify-summarize.py" "$V/out"; summary=$?

# A tree that does not balance is reported by the IDE itself in its log.
broken=$(grep -a -c 'Unbalanced tree' "$V/log/idea.log")
echo "broken syntax trees while parsing partial texts: $broken"
grep -a -B12 'Unbalanced tree' "$V/log/idea.log" | grep -a -E 'Last Action|Current Command|at ru\.wildberries' | sort -u | cut -c1-200 | head -5

[ "$status" -eq 0 ] || summary=$status
exit $(( summary + (broken > 0) ))
