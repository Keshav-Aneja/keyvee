package com.keyvee.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class MainTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `usage lists all commands`() {
        val output = ByteArrayOutputStream()
        val exit = runCli(arrayOf("help"), PrintStream(output), PrintStream(output))
        val text = output.toString(Charsets.UTF_8)

        assertEquals(0, exit)
        for (command in listOf("synth", "analyze", "eval", "sweep", "bench", "summary")) {
            assertTrue(text.contains(command), "usage is missing $command")
        }
    }

    @Test
    fun `main dispatches synth`() {
        val output = ByteArrayOutputStream()
        val exit = runCli(
            arrayOf(
                "synth",
                "--out",
                tempDir.resolve("corpus").toString(),
                "--cases",
                "silence",
                "--seed",
                "1"
            ),
            PrintStream(output),
            PrintStream(output)
        )

        assertEquals(0, exit, output.toString(Charsets.UTF_8))
        assertTrue(Files.isRegularFile(tempDir.resolve("corpus/manifest.json")))
    }
}
