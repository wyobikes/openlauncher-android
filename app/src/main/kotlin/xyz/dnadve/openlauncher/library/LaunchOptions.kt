package xyz.dnadve.openlauncher.library

/**
 * A game's launch options, read the way Steam and the desktop launcher read them: `%command%`
 * stands for the game, so `NAME=value` words before it are environment variables and the words
 * after it are passed to the game. Without `%command%` the whole text is arguments for the game.
 *
 * On a PC, other words before `%command%` name a program to run the game through (`mangohud`,
 * `gamemoderun`). There are no such programs here, so those words are set aside in [ignored] for
 * the screen to mention, rather than silently dropped or wrongly handed to the game.
 */
data class LaunchOptions(val env: Map<String, String>, val args: List<String>, val ignored: List<String>) {
  companion object {
    private const val TOKEN = "%command%"
    private val variable = Regex("([A-Za-z_][A-Za-z0-9_]*)=(.*)", RegexOption.DOT_MATCHES_ALL)

    fun parse(text: String): LaunchOptions {
      val options = text.trim()
      val at = options.lowercase().indexOf(TOKEN)
      if (at < 0) return LaunchOptions(emptyMap(), splitWords(options), emptyList())
      val env = LinkedHashMap<String, String>()
      val ignored = ArrayList<String>()
      for (word in splitWords(options.substring(0, at))) {
        val match = variable.matchEntire(word)
        if (match != null) env[match.groupValues[1]] = match.groupValues[2] else ignored += word
      }
      // A second %command% would mean the game twice; whatever follows the first is for the game.
      val after = options.substring(at + TOKEN.length).replace(TOKEN, "", ignoreCase = true)
      return LaunchOptions(env, splitWords(after), ignored)
    }

    /** Splits a command line into words, keeping "double" and 'single' quoted parts whole. */
    internal fun splitWords(text: String): List<String> {
      val words = ArrayList<String>()
      val current = StringBuilder()
      var quote: Char? = null
      // A pair of quotes with nothing between them is still a word: an empty one.
      var started = false
      for (c in text) {
        when {
          quote != null -> if (c == quote) quote = null else current.append(c)
          c == '"' || c == '\'' -> {
            quote = c
            started = true
          }
          c.isWhitespace() -> {
            if (started || current.isNotEmpty()) {
              words += current.toString()
              current.clear()
              started = false
            }
          }
          else -> current.append(c)
        }
      }
      if (started || current.isNotEmpty()) words += current.toString()
      return words
    }
  }
}
