package com.keyvee.cli

import java.io.PrintStream
import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(runCli(args))
}

fun runCli(
    args: Array<String>,
    out: PrintStream = System.out,
    err: PrintStream = System.err
): Int {
    if (args.isEmpty() || args[0] == "help" || args[0] == "--help" || args[0] == "-h") {
        printUsage(out)
        return 0
    }

    return try {
        dispatch(args[0], parseOptions(args.drop(1)), out)
        0
    } catch (exception: IllegalArgumentException) {
        err.println("error: ${exception.message}")
        2
    } catch (exception: Exception) {
        err.println("error: ${exception.message ?: exception::class.simpleName}")
        1
    }
}

private fun dispatch(
    command: String,
    options: Map<String, String>,
    out: PrintStream
) {
    when (command) {
        "synth" -> {
            checkOptions(options, setOf("out", "cases", "seed"))
            val outputDirectory = Path.of(requireOption(options, "out"))
            val cases = options["cases"]
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?.takeIf { it.isNotEmpty() }
                ?: SyntheticCorpus.ALL_CASES
            val seed = options["seed"]?.let {
                it.toLongOrNull() ?: throw IllegalArgumentException("--seed must be a 64-bit integer")
            } ?: SyntheticCorpus.DEFAULT_SEED
            val manifest = SyntheticCorpus.generate(outputDirectory, cases, seed)
            out.println("Generated ${manifest.clips.size} clips")
            out.println("Manifest: ${outputDirectory.resolve("manifest.json").toAbsolutePath().normalize()}")
            out.println("Audio: ${outputDirectory.resolve("audio").toAbsolutePath().normalize()}")
        }

        "analyze" -> {
            checkOptions(options, setOf("wav", "expected", "json", "label", "onset-ms"))
            val wav = Path.of(requireOption(options, "wav"))
            val expected = requireInt(options, "expected")
            val label = options["label"]?.let {
                it.toIntOrNull() ?: throw IllegalArgumentException("--label must be an integer")
            } ?: expected
            val onsetMs = options["onset-ms"]?.let {
                it.toDoubleOrNull() ?: throw IllegalArgumentException("--onset-ms must be a number")
            } ?: 100.0
            require(onsetMs >= 0.0) { "--onset-ms must be non-negative" }
            requireMidi(expected, "--expected")
            requireMidi(label, "--label")
            AnalyzeCommand.run(
                wavPath = wav,
                expectedMidi = expected,
                labelMidi = label,
                onsetMs = onsetMs,
                jsonPath = options["json"]?.let { Path.of(it) },
                out = out
            )
        }

        "eval" -> {
            checkOptions(options, setOf("manifest", "out", "csv"))
            val manifestPath = Path.of(requireOption(options, "manifest"))
            val report = Evaluator.evaluate(manifestPath)
            val output = options["out"]?.let { Path.of(it) }
            if (output == null) {
                out.print(Evaluator.renderMarkdown(report))
            } else {
                Evaluator.writeMarkdown(output, report)
                out.println("Wrote report: ${output.toAbsolutePath().normalize()}")
            }
            options["csv"]?.let { csv ->
                val csvPath = Path.of(csv)
                Evaluator.writeCsv(csvPath, report)
                out.println("Wrote CSV: ${csvPath.toAbsolutePath().normalize()}")
            }
            out.println(
                "Evaluated ${report.manifest.clips.size} clips, ${report.steps.size} steps, " +
                    "${report.metrics.decisions} non-NONE decisions"
            )
        }

        "sweep" -> {
            checkOptions(options, setOf("manifest", "param", "from", "to", "step", "out"))
            val manifestPath = Path.of(requireOption(options, "manifest"))
            val parameter = requireOption(options, "param")
            val from = requireDouble(options, "from")
            val to = requireDouble(options, "to")
            val step = requireDouble(options, "step")
            SweepCommand.run(
                manifestPath = manifestPath,
                parameter = parameter,
                from = from,
                to = to,
                step = step,
                outputPath = options["out"]?.let { Path.of(it) },
                out = out
            )
        }

        "bench" -> {
            checkOptions(options, setOf("wav", "repeat"))
            val repeat = options["repeat"]?.let {
                it.toIntOrNull() ?: throw IllegalArgumentException("--repeat must be an integer")
            } ?: 10
            BenchCommand.run(
                wavPath = Path.of(requireOption(options, "wav")),
                repeat = repeat,
                out = out
            )
        }

        "summary" -> {
            checkOptions(options, setOf("wav"))
            SummaryCommand.run(
                wavPath = Path.of(requireOption(options, "wav")),
                out = out
            )
        }

        else -> throw IllegalArgumentException(
            "Unknown command '$command'. Run the CLI without arguments for usage."
        )
    }
}

private fun parseOptions(args: List<String>): Map<String, String> {
    val options = LinkedHashMap<String, String>()
    var index = 0
    while (index < args.size) {
        val argument = args[index]
        if (!argument.startsWith("--") || argument == "--") {
            throw IllegalArgumentException("Unexpected argument '$argument'")
        }
        val equalsAt = argument.indexOf('=')
        if (equalsAt >= 0) {
            val key = argument.substring(2, equalsAt)
            val value = argument.substring(equalsAt + 1)
            require(key.isNotEmpty()) { "Empty option name" }
            require(options.put(key, value) == null) { "Duplicate option --$key" }
            index++
        } else {
            val key = argument.substring(2)
            require(key.isNotEmpty()) { "Empty option name" }
            require(index + 1 < args.size) { "Missing value for --$key" }
            val value = args[index + 1]
            require(!value.startsWith("--")) { "Missing value for --$key" }
            require(options.put(key, value) == null) { "Duplicate option --$key" }
            index += 2
        }
    }
    return options
}

private fun checkOptions(options: Map<String, String>, allowed: Set<String>) {
    val unknown = options.keys - allowed
    require(unknown.isEmpty()) {
        "Unknown option(s): ${unknown.joinToString(", ") { "--$it" }}"
    }
}

private fun requireOption(options: Map<String, String>, name: String): String =
    options[name] ?: throw IllegalArgumentException("Missing required option --$name")

private fun requireInt(options: Map<String, String>, name: String): Int {
    val raw = requireOption(options, name)
    return raw.toIntOrNull() ?: throw IllegalArgumentException("--$name must be an integer")
}

private fun requireDouble(options: Map<String, String>, name: String): Double {
    val raw = requireOption(options, name)
    return raw.toDoubleOrNull() ?: throw IllegalArgumentException("--$name must be a number")
}

private fun requireMidi(value: Int, option: String) {
    require(value in 0..127) { "$option must be a MIDI value in 0..127" }
}

private fun printUsage(out: PrintStream) {
    out.println(
        """
        Keyvee JVM detector workbench

        Usage:
          synth   --out <dir> [--cases scale,chromatic,repeats,octaves,fifths,thirds,wrong,silence,noise,notes] [--seed N]
          analyze --wav <file> --expected <midi> [--json <out>] [--label <midi>] [--onset-ms N]
          eval    --manifest <file> [--out <report.md>] [--csv <report.csv>]
          sweep   --manifest <file> --param <field> --from <a> --to <b> --step <c> [--out <report.md>]
          bench   --wav <file> [--repeat N]
          summary --wav <file>

        Command help:
          Use --key=value or --key value for options. All paths are relative to
          the current directory; manifest audio paths are relative to the
          manifest file, as required by the corpus schema.
        """.trimIndent()
    )
}
