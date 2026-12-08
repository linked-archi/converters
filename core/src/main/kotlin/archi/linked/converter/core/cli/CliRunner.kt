package archi.linked.converter.core.cli

import picocli.CommandLine

/**
 * Entry point every converter's `main` goes through, so a bad invocation looks the same
 * whichever CLI the user reached for.
 *
 * Picocli's default handler rethrows whatever a command threw, which surfaces a stack trace
 * and an exit code of `1`. That is right for a defect and wrong for bad input: a rejected
 * `--model-id` or an invalid diagram index is a message the user needs to read, not a trace.
 * Those arrive as [IllegalArgumentException] — Kotlin's `require` — and are reported as a
 * single line with exit code `2`, the same code the commands already use for "setup failed
 * before any work started". Anything else keeps the stack trace, because an unexpected
 * failure is worth seeing in full.
 */
object CliRunner {

    /**
     * Whether [ex] represents bad input rather than a defect, i.e. something the user can
     * fix from the message alone. Commands that catch their own failures use this to decide
     * whether a stack trace is worth logging.
     */
    fun isUserError(ex: Throwable): Boolean = ex is IllegalArgumentException && ex.message != null

    /** Runs [command] with [args] and returns the process exit code. */
    fun run(command: Any, args: Array<String>): Int =
        CommandLine(command)
            .setExecutionExceptionHandler { ex, cmd, _ ->
                if (isUserError(ex)) {
                    cmd.err.println("[ERROR] ${ex.message}")
                    2
                } else {
                    throw ex
                }
            }
            .execute(*args)
}
