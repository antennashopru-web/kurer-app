#!/bin/bash
D=/home/claude/kt/lib17
exec java -cp "$D/kotlin-compiler-embeddable-1.7.22.jar:$D/kotlin-stdlib-1.7.22.jar:$D/kotlin-script-runtime-1.7.22.jar:$D/kotlin-reflect-1.7.22.jar:$D/kotlin-daemon-embeddable-1.7.22.jar:$D/trove4j-1.0.20200330.jar:$D/annotations-13.0.jar:$D/jna-5.6.0.jar" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-reflect -no-jdk "$@"
