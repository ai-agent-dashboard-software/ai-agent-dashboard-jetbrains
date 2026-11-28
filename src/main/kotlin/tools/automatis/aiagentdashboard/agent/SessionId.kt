package tools.automatis.aiagentdashboard.agent

private val CANONICAL_SESSION_ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

private const val SESSION_ID_LENGTH = 36

/**
 * The session id of a harness when [text] is one, and null otherwise: a canonical lower-case UUID, which is 36 characters of
 * lower-case hexadecimal digits and four hyphens, in the groups 8-4-4-4-12, and nothing else. It is the one rule for every session id
 * the plugin takes, from the session file, from the stored state and for the command that restores a session, so no other text can be
 * taken for an id, and a command line never holds anything but digits, letters a to f and hyphens of it.
 */
internal fun canonicalSessionId(text: String?): String? =
    text?.takeIf { it.length == SESSION_ID_LENGTH && CANONICAL_SESSION_ID.matches(it) }
