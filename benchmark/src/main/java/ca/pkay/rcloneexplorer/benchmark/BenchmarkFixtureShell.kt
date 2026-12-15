package ca.pkay.rcloneexplorer.benchmark

/** Executes a shell command and returns its combined textual output. */
internal fun interface ShellCommandRunner {
    fun execute(command: String): String
}

internal enum class FixtureCleanupResult {
    ABSENT,
    UNOWNED,
    MISMATCH,
    UNEXPECTED,
    INCOMPLETE,
    SYMLINK,
    REMOVED,
    CLEANUP_FAILED,
    UNKNOWN,
}

/**
 * Owns the shell commands and verification used to create and remove fixture directories on a
 * device. The macrobenchmarks and behavior tests both exercise these builders and the combined
 * prepare/remove entry points; cleanup never recursively deletes a directory.
 */
internal object BenchmarkFixtureShell {
    fun prepareOwnedFixture(
        shell: ShellCommandRunner,
        parentDirectory: String,
        directoryName: String,
        fileNames: List<String>,
    ): String {
        val directory = BenchmarkFixtureStorage.directoryPath(parentDirectory, directoryName)
        BenchmarkFixtureStorage.requireValidFileNames(fileNames)
        try {
            val shellOutput = shell.execute(createCommand(parentDirectory, directoryName, fileNames))
            val expected = (fileNames + BenchmarkFixtureStorage.MARKER_FILE_NAME).toSet()
            val actual =
                shell
                    .execute(listEntriesCommand(parentDirectory, directoryName))
                    .lineSequence()
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .toSet()
            check(actual == expected) {
                "Unable to prepare deterministic fixture in $directory " +
                    "(shell output: $shellOutput; missing=${expected - actual}; " +
                    "unexpected=${actual - expected})"
            }
            val marker = shell.execute(readMarkerCommand(parentDirectory, directoryName)).trim()
            check(BenchmarkFixtureStorage.isOwnedMarker(directoryName, marker)) {
                "Fixture ownership marker missing or mismatched in $directory " +
                    "(marker=$marker, shell output: $shellOutput)"
            }
        } catch (e: Exception) {
            val cleanup =
                runCatching {
                    removeOwnedFixture(
                        shell = shell,
                        parentDirectory = parentDirectory,
                        directoryName = directoryName,
                        fileNames = fileNames,
                        allowPartial = true,
                    )
                }
            val cleanupSummary =
                cleanup.fold(
                    onSuccess = { result -> result.name },
                    onFailure = { error ->
                        "CLEANUP_COMMAND_FAILED(${error.message ?: "unknown error"})"
                    },
                )
            val failure =
                IllegalStateException(
                    "${e.message ?: "Unable to prepare fixture"} " +
                        "(prepare-failure cleanup for $directoryName: $cleanupSummary)",
                    e,
                )
            cleanup.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        return directory
    }

    fun removeOwnedFixture(
        shell: ShellCommandRunner,
        parentDirectory: String,
        directoryName: String,
        fileNames: List<String>,
        allowPartial: Boolean = false,
    ): FixtureCleanupResult {
        val output =
            shell.execute(
                cleanupCommand(
                    parentDirectory = parentDirectory,
                    directoryName = directoryName,
                    fileNames = fileNames,
                    allowPartial = allowPartial,
                ),
            )
        return parseCleanupResult(output)
    }

    fun createCommand(
        parentDirectory: String,
        directoryName: String,
        fileNames: List<String>,
    ): String {
        BenchmarkFixtureStorage.requireValidFileNames(fileNames)
        val directory = BenchmarkFixtureStorage.directoryPath(parentDirectory, directoryName)
        val quotedDirectory = shellQuote(directory)
        val quotedMarker = shellQuote(BenchmarkFixtureStorage.markerPath(parentDirectory, directoryName))
        val markerContent = shellQuote(BenchmarkFixtureStorage.markerContent(directoryName))
        val quotedFiles = fileNames.map { name -> shellQuote("$directory/$name") }
        val cleanupScript =
            "rm -f ${(quotedFiles + quotedMarker).joinToString(" ")} 2>/dev/null; " +
                "rmdir $quotedDirectory 2>/dev/null"
        val cleanupOnFailure = "trap ${shellQuote(cleanupScript)} 0"
        return buildString {
            append("if [ -e $quotedDirectory ] || [ -L $quotedDirectory ]; ")
            append("then echo EXISTS; exit 1; fi; ")
            append("mkdir $quotedDirectory || { echo MKDIR_FAILED; exit 1; }; ")
            append("$cleanupOnFailure; ")
            append("printf '%s\\n' $markerContent > $quotedMarker || { echo MARKER_FAILED; exit 1; }; ")
            append("touch ${quotedFiles.joinToString(" ")} || { echo TOUCH_FAILED; exit 1; }; ")
            append("trap - 0; echo CREATED")
        }
    }

    fun cleanupCommand(
        parentDirectory: String,
        directoryName: String,
        fileNames: List<String>,
        allowPartial: Boolean,
    ): String {
        BenchmarkFixtureStorage.requireValidFileNames(fileNames)
        val directory = BenchmarkFixtureStorage.directoryPath(parentDirectory, directoryName)
        val markerPath = BenchmarkFixtureStorage.markerPath(parentDirectory, directoryName)
        val markerContent = shellQuote(BenchmarkFixtureStorage.markerContent(directoryName))
        val quotedNames = fileNames.joinToString(" ") { name -> shellQuote(name) }
        val allowedPatterns =
            (fileNames + BenchmarkFixtureStorage.MARKER_FILE_NAME)
                .joinToString("|") { name -> shellQuote(name) }
        val strictIncompleteCheck =
            if (allowPartial) {
                ""
            } else {
                "missing=0; for name in $quotedNames; do " +
                    "[ -f \"\$dir/\$name\" ] || missing=1; done; " +
                    "if [ \"\$missing\" -ne 0 ]; then echo INCOMPLETE; else "
            }
        val strictClose = if (allowPartial) "" else "fi; "
        return buildString {
            append("dir=${shellQuote(directory)}; marker=${shellQuote(markerPath)}; ")
            append("if [ -L \"\$dir\" ]; then echo SYMLINK; ")
            append("elif [ ! -e \"\$dir\" ]; then echo ABSENT; ")
            append("elif [ ! -d \"\$dir\" ]; then echo UNOWNED; ")
            append("elif [ -L \"\$marker\" ]; then echo SYMLINK; ")
            append("elif [ ! -f \"\$marker\" ]; then echo UNOWNED; ")
            append("elif [ \"\$(cat \"\$marker\")\" != $markerContent ]; then echo MISMATCH; ")
            append("else symlink=0; unexpected=0; ")
            append("for entry in \"\$dir\"/* \"\$dir\"/.*; do ")
            append("if [ -L \"\$entry\" ]; then symlink=1; break; fi; ")
            append("if [ ! -e \"\$entry\" ]; then continue; fi; ")
            append("name=\${entry##*/}; ")
            append("case \"\$name\" in .|..) continue ;; $allowedPatterns) ;; ")
            append("*) unexpected=1 ;; esac; ")
            append("done; ")
            append("if [ \"\$symlink\" -ne 0 ]; then echo SYMLINK; ")
            append("elif [ \"\$unexpected\" -ne 0 ]; then echo UNEXPECTED; ")
            append("else $strictIncompleteCheck")
            append("ok=1; for name in $quotedNames; do ")
            append("entry=\"\$dir/\$name\"; ")
            append("if [ -e \"\$entry\" ] || [ -L \"\$entry\" ]; then ")
            append("rm -f \"\$entry\" || ok=0; fi; done; ")
            append("rm -f \"\$marker\" || ok=0; ")
            append("if [ \"\$ok\" -eq 1 ] && rmdir \"\$dir\" 2>/dev/null; ")
            append("then echo REMOVED; else echo CLEANUP_FAILED; fi; ")
            append("$strictClose")
            append("fi; fi")
        }
    }

    fun listEntriesCommand(
        parentDirectory: String,
        directoryName: String,
    ): String = "ls -A ${shellQuote(BenchmarkFixtureStorage.directoryPath(parentDirectory, directoryName))}"

    fun readMarkerCommand(
        parentDirectory: String,
        directoryName: String,
    ): String = "cat ${shellQuote(BenchmarkFixtureStorage.markerPath(parentDirectory, directoryName))}"

    fun parseCleanupResult(output: String): FixtureCleanupResult {
        val token = output.lineSequence().map(String::trim).lastOrNull(String::isNotEmpty)
        return FixtureCleanupResult.entries.firstOrNull { result -> result.name == token }
            ?: FixtureCleanupResult.UNKNOWN
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
