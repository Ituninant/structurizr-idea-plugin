#!/bin/sh
ZIP="$1"; REPO="$2"; V="$3"
HERE="$(cd "$(dirname "$0")" && pwd)"
IDEA="/Applications/IntelliJ IDEA.app/Contents/MacOS/idea"
NAME="Structurizr"

if [ ! -d "$V/project" ]; then
  mkdir -p "$V/project"
  rsync -a --exclude .git --exclude .idea "$REPO/" "$V/project/"
  printf 'idea.config.path=%s/config\nidea.system.path=%s/system\nidea.log.path=%s/log\n' "$V" "$V" "$V" > "$V/idea.properties"
fi
rm -rf "$V/project/zz-samples"
mkdir -p "$V/project/zz-samples"
cp "$HERE/samples/"*.dsl "$V/project/zz-samples/"
printf '%s\n' "<component name=\"InspectionProjectProfileManager\"><profile version=\"1.0\"><option name=\"myName\" value=\"Verify\" /><inspection_tool class=\"${NAME}Diagnostics\" enabled=\"true\" level=\"WEAK WARNING\" enabled_by_default=\"true\" /></profile></component>" > "$V/profile.xml"
mkdir -p "$V/config/plugins/diagnostics-switch/META-INF" "$V/system" "$V/log" "$V/out" "$V/stage"
printf '%s\n' "<idea-plugin><id>org.itanton.diagnostics</id><name>itanton diagnostics switch</name><vendor>itanton</vendor><description>Enables the internal diagnostics of ${NAME} DSL.</description><depends>com.intellij.modules.platform</depends></idea-plugin>" > "$V/config/plugins/diagnostics-switch/META-INF/plugin.xml"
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
grep -a -i -A80 'Problems found loading plugins' "$V/log/idea.log" | grep -i -E 'itanton|nonexistent|not found|cannot load|missing' | grep -v 'Loaded custom plugins' | sort -u | cut -c1-230 | head -8
echo "   (end)"
echo "--- errors in the IDE log that mention our plugin ---"
grep -a -B2 -A12 'org.itanton.structurizr' "$V/log/idea.log" | grep -a -E 'SEVERE|ERROR|Exception|org\.itanton' | cut -c1-240 | head -12
echo "   (end)"

python3 "$HERE/verify-summarize.py" "$V/out"; summary=$?

broken=$(grep -a -c 'Unbalanced tree' "$V/log/idea.log")
echo "broken syntax trees while parsing partial texts: $broken"
grep -a -B12 'Unbalanced tree' "$V/log/idea.log" | grep -a -E 'Last Action|Current Command|at org\.itanton' | sort -u | cut -c1-200 | head -5

[ "$status" -eq 0 ] || summary=$status

printf '%s\n' "-Djava.awt.headless=true" > "$V/headless.vmoptions"
rm -f "$V/selftest.txt"
start=$(date +%s)
IDEA_PROPERTIES="$V/idea.properties" IDEA_VM_OPTIONS="$V/headless.vmoptions" "$IDEA" structurizr-selftest "$V/project" "$V/selftest.txt" > "$V/selftest.stdout" 2> "$V/selftest.stderr"
echo "--- self-test in editors: exit=$? duration=$(( $(date +%s) - start ))s ---"
cp "$HERE/samples/"*.dsl "$V/project/zz-samples/"
if [ -f "$V/selftest.txt" ]; then
  cut -c1-220 "$V/selftest.txt"
  grep -a -B2 -A12 'org.itanton.structurizr' "$V/selftest.stderr" | grep -a -E 'SEVERE|ERROR|Exception|org\.itanton' | cut -c1-240 | head -12
else
  echo "SELFTEST report FAIL: the IDE wrote no report"
fi
selftest=0
if [ ! -f "$V/selftest.txt" ] || ! grep -q '^SELFTEST summary ' "$V/selftest.txt" || grep -q ' FAIL ' "$V/selftest.txt"; then
  selftest=1
fi
JAR=$(ls "$V"/config/plugins/structurizr-idea-plugin/lib/ | grep -E '^structurizr-idea-plugin-[0-9.]+\.jar$' | sed "s#^#$V/config/plugins/structurizr-idea-plugin/lib/#")
icon=$(unzip -p "$JAR" META-INF/plugin.xml | sed -n 's/.*icon="\/\([^"]*\)".*/\1/p')
if [ -n "$icon" ] && unzip -l "$JAR" | grep -q " $icon\$"; then
  echo "tool-window-icon ok $icon is in the jar"
else
  echo "tool-window-icon FAIL plugin.xml names /$icon, which is not a file of the jar"
  selftest=1
fi

exit $(( summary + (broken > 0) + selftest ))
