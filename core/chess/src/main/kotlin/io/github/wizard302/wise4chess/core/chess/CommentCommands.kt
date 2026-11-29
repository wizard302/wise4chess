package io.github.wizard302.wise4chess.core.chess

/**
 * Embedded commands in PGN comments, such as `[%eval 0.32]` or `[%clk 0:03:12]`. They carry
 * data for programs and are not part of what a person wrote, so they are hidden when a
 * comment is shown and kept when it is edited.
 */
object CommentCommands {
    private val COMMAND = Regex("""\[%(\w+)\s*([^\]]*)]""")

    /** The words of [comment] without its commands. */
    fun text(comment: String): String = COMMAND.replace(comment, " ").trim().replace(Regex("\\s+"), " ")

    /** The value of the first command called [name], or null. */
    fun get(comment: String, name: String): String? =
        COMMAND.findAll(comment).firstOrNull { it.groupValues[1] == name }?.groupValues?.get(2)?.trim()

    /** [comment] with the command [name] set to [value], or removed when [value] is null. */
    fun set(comment: String, name: String, value: String?): String {
        val others = COMMAND.findAll(comment).filter { it.groupValues[1] != name }.map { it.value }.toList()
        val commands = others + listOfNotNull(value?.let { "[%$name $it]" })
        return join(text(comment), commands)
    }

    /** [comment] with its words replaced by [text]; the commands stay. */
    fun replaceText(comment: String, text: String): String =
        join(text.trim().replace(Regex("\\s+"), " "), COMMAND.findAll(comment).map { it.value }.toList())

    private fun join(text: String, commands: List<String>): String =
        (commands + listOf(text).filter { it.isNotEmpty() }).joinToString(" ")
}
