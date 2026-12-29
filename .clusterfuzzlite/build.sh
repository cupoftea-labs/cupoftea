#!/bin/bash -eu
# ClusterFuzzLite build script for CupOfTea JVM parsers (Jazzer).

mkdir -p "$OUT/deps"

# Build only the parser modules and their transitive dependencies (fast CI build).
mvn -B package dependency:copy-dependencies \
  -pl cupoftea-csv,cupoftea-json,cupoftea-xml,cupoftea-yaml -am \
  -DskipTests \
  -Dspotbugs.skip=true \
  -Dcyclonedx.skip=true \
  -Dmaven.javadoc.skip=true \
  -DincludeScope=runtime \
  -DoutputDirectory="$OUT/deps"

# Copy built CupOfTea module JARs (excluding sources/javadoc/tests).
for jar in cupoftea-*/target/cupoftea-*.jar; do
  if [ -f "$jar" ] && [[ "$jar" != *-sources.jar ]] && [[ "$jar" != *-javadoc.jar ]] && [[ "$jar" != *-tests.jar ]] && [[ "$jar" != *original-* ]]; then
    cp "$jar" "$OUT/deps/"
  fi
done

ALL_JARS=$(cd "$OUT/deps" && ls -1 *.jar)
BUILD_CLASSPATH=$(echo "$ALL_JARS" | xargs printf -- "$OUT/deps/%s:")"$JAZZER_API_PATH"
RUNTIME_CLASSPATH=$(echo "$ALL_JARS" | xargs printf -- "\$this_dir/deps/%s:")"\$this_dir"

for fuzzer in "$SRC"/cupoftea/.clusterfuzzlite/fuzzers/*Fuzzer.java; do
  fuzzer_basename=$(basename -s .java "$fuzzer")
  javac -cp "$BUILD_CLASSPATH" -d "$OUT" "$fuzzer"

  cat <<EOF > "$OUT/$fuzzer_basename"
#!/bin/bash
# LLVMFuzzerTestOneInput for fuzzer detection.
this_dir=\$(dirname "\$0")
if [[ "\$@" =~ (^| )-runs=[0-9]+($| ) ]]; then
  mem_settings='-Xmx1900m:-Xss900k:--add-modules=jdk.incubator.vector'
else
  mem_settings='-Xmx2048m:-Xss1024k:--add-modules=jdk.incubator.vector'
fi
LD_LIBRARY_PATH="$JVM_LD_LIBRARY_PATH":\$this_dir \\
\$this_dir/jazzer_driver --agent_path=\$this_dir/jazzer_agent_deploy.jar \\
--cp=$RUNTIME_CLASSPATH \\
--target_class=$fuzzer_basename \\
--instrumentation_includes=com.cupoftea.** \\
--jvm_args="\$mem_settings" \\
"\$@"
EOF
  chmod u+x "$OUT/$fuzzer_basename"
done
