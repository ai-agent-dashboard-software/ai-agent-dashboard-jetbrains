package tools.automatis.aiagentdashboard.hooks

import java.nio.file.Files
import java.nio.file.Path

/**
 * A program `agy` of a test: a shell script that does what `agy plugin install <directory>` and `agy plugin uninstall <name>` do to the home
 * directory (checked on Antigravity CLI 1.5.20 with a throwaway home): the directory is copied to `config/plugins/<name>`, the name being the
 * `name` of its `plugin.json`, and the command prints what it did; an install of a directory that is not there fails with 1. Every call
 * is appended to `calls.txt` next to the program.
 */
internal object FakeAgy {
    fun install(
        binDirectory: Path,
        geminiHome: Path,
    ): Path {
        Files.createDirectories(binDirectory)
        val program = binDirectory.resolve("agy")
        val calls = binDirectory.resolve("calls.txt")
        Files.writeString(
            program,
            """
            |#!/bin/sh
            |echo "${'$'}*" >> '$calls'
            |[ "${'$'}1" = plugin ] || exit 2
            |plugins='$geminiHome/config/plugins'
            |case "${'$'}2" in
            |  install)
            |    [ -d "${'$'}3" ] || { echo "Error: install target must be a directory: ${'$'}3"; exit 1; }
            |    name=${'$'}(sed -n 's/.*"name": *"\([a-z0-9-]*\)".*/\1/p' "${'$'}3/plugin.json" | head -n 1)
            |    [ -n "${'$'}name" ] || exit 1
            |    mkdir -p "${'$'}plugins"
            |    rm -rf "${'$'}plugins/${'$'}name"
            |    cp -R "${'$'}3" "${'$'}plugins/${'$'}name"
            |    echo "Installed to ${'$'}plugins/${'$'}name"
            |    ;;
            |  uninstall)
            |    rm -rf "${'$'}plugins/${'$'}3"
            |    echo "Uninstalled plugin \"${'$'}3\""
            |    ;;
            |  *) exit 2 ;;
            |esac
            |
            """.trimMargin(),
        )
        program.toFile().setExecutable(true)
        return program
    }

    /** The calls that the program got, one line each: the arguments. */
    fun calls(binDirectory: Path): List<String> {
        val file = binDirectory.resolve("calls.txt")
        return if (Files.exists(file)) Files.readAllLines(file) else emptyList()
    }
}
