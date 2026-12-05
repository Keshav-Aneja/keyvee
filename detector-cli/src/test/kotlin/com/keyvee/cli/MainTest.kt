package com.keyvee.cli

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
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
        assertTrue(text.contains("chords"), "usage is missing the chords synth case")
        assertTrue(text.contains("--expected <midi[,midi...]>"))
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

    @Test
    fun `parses comma-separated midi sets for analyze`() {
        assertArrayEquals(intArrayOf(60, 64, 67), parseMidiSet("60, 64,67", "--expected"))
        assertArrayEquals(intArrayOf(60), parseMidiSet("60", "--expected"))
        assertArrayEquals(intArrayOf(60, 67), parseMidiSet("67,60,67", "--label"))

        assertThrows(IllegalArgumentException::class.java) {
            parseMidiSet("60,,67", "--expected")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseMidiSet("60,128", "--expected")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseMidiSet("60,not-a-note", "--expected")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseMidiSet((60..72).joinToString(","), "--expected")
        }
    }
}
