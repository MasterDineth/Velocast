package com.mastersoft.velocast.server

import android.view.KeyCharacterMap
import android.view.KeyEvent
import com.mastersoft.velocast.protocol.KeyAction
import com.mastersoft.velocast.server.platform.ClipboardBackend

/** One key transition emitted when typing ASCII text on the old phone. */
data class KeyStroke(val action: KeyAction, val keyCode: Int, val metaState: Int = 0)

/** Maps a single ASCII character to the key transitions needed to type it. */
fun interface CharKeyMapper {
    fun mapAsciiChar(ch: Char): List<KeyStroke>?
}

/** Route chosen by [TextInputProcessor] for an incoming `TEXT` packet. */
enum class TextRoute {
    ASCII_KEY_EVENTS,
    CLIPBOARD_PASTE,
    CLIPBOARD_UNAVAILABLE
}

/**
 * Pure-JVM US-QWERTY / Android `Virtual.kcm` character-to-keystroke map used on JVM unit tests
 * and as fallback when `KeyCharacterMap.VIRTUAL_KEYBOARD` cannot map a character.
 */
object AsciiKeyMap : CharKeyMapper {
    private const val ASCII_PRINTABLE_MIN = 0x20
    private const val ASCII_PRINTABLE_MAX = 0x7E
    private const val SHIFT_META = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON

    private val specialMap: Map<Char, Pair<Int, Boolean>> = mapOf(
        ' ' to (KeyEvent.KEYCODE_SPACE to false),
        '\n' to (KeyEvent.KEYCODE_ENTER to false),
        '\t' to (KeyEvent.KEYCODE_TAB to false),
        '-' to (KeyEvent.KEYCODE_MINUS to false),
        '=' to (KeyEvent.KEYCODE_EQUALS to false),
        '[' to (KeyEvent.KEYCODE_LEFT_BRACKET to false),
        ']' to (KeyEvent.KEYCODE_RIGHT_BRACKET to false),
        '\\' to (KeyEvent.KEYCODE_BACKSLASH to false),
        ';' to (KeyEvent.KEYCODE_SEMICOLON to false),
        '\'' to (KeyEvent.KEYCODE_APOSTROPHE to false),
        ',' to (KeyEvent.KEYCODE_COMMA to false),
        '.' to (KeyEvent.KEYCODE_PERIOD to false),
        '/' to (KeyEvent.KEYCODE_SLASH to false),
        '`' to (KeyEvent.KEYCODE_GRAVE to false),
        '!' to (KeyEvent.KEYCODE_1 to true),
        '@' to (KeyEvent.KEYCODE_2 to true),
        '#' to (KeyEvent.KEYCODE_3 to true),
        '$' to (KeyEvent.KEYCODE_4 to true),
        '%' to (KeyEvent.KEYCODE_5 to true),
        '^' to (KeyEvent.KEYCODE_6 to true),
        '&' to (KeyEvent.KEYCODE_7 to true),
        '*' to (KeyEvent.KEYCODE_8 to true),
        '(' to (KeyEvent.KEYCODE_9 to true),
        ')' to (KeyEvent.KEYCODE_0 to true),
        '_' to (KeyEvent.KEYCODE_MINUS to true),
        '+' to (KeyEvent.KEYCODE_EQUALS to true),
        '{' to (KeyEvent.KEYCODE_LEFT_BRACKET to true),
        '}' to (KeyEvent.KEYCODE_RIGHT_BRACKET to true),
        '|' to (KeyEvent.KEYCODE_BACKSLASH to true),
        ':' to (KeyEvent.KEYCODE_SEMICOLON to true),
        '"' to (KeyEvent.KEYCODE_APOSTROPHE to true),
        '<' to (KeyEvent.KEYCODE_COMMA to true),
        '>' to (KeyEvent.KEYCODE_PERIOD to true),
        '?' to (KeyEvent.KEYCODE_SLASH to true),
        '~' to (KeyEvent.KEYCODE_GRAVE to true)
    )

    fun isAsciiTypeable(ch: Char): Boolean =
        ch.code in ASCII_PRINTABLE_MIN..ASCII_PRINTABLE_MAX || ch == '\n' || ch == '\t'

    override fun mapAsciiChar(ch: Char): List<KeyStroke>? {
        val spec = resolveKeySpec(ch)
        return if (spec == null) {
            null
        } else if (!spec.second) {
            listOf(
                KeyStroke(KeyAction.DOWN, spec.first, 0),
                KeyStroke(KeyAction.UP, spec.first, 0)
            )
        } else {
            listOf(
                KeyStroke(KeyAction.DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, SHIFT_META),
                KeyStroke(KeyAction.DOWN, spec.first, SHIFT_META),
                KeyStroke(KeyAction.UP, spec.first, SHIFT_META),
                KeyStroke(KeyAction.UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0)
            )
        }
    }

    private fun resolveKeySpec(ch: Char): Pair<Int, Boolean>? = when (ch) {
        in 'a'..'z' -> (KeyEvent.KEYCODE_A + (ch - 'a')) to false
        in 'A'..'Z' -> (KeyEvent.KEYCODE_A + (ch - 'A')) to true
        in '0'..'9' -> (KeyEvent.KEYCODE_0 + (ch - '0')) to false
        else -> specialMap[ch]
    }
}

/**
 * Android [KeyCharacterMap.VIRTUAL_KEYBOARD]-backed [CharKeyMapper] with automatic fallback to
 * [AsciiKeyMap] on JVM test runs or unmapped ASCII characters.
 */
class VirtualKeyboardCharKeyMapper(
    private val fallback: CharKeyMapper = AsciiKeyMap,
    private val logger: Logger? = null
) : CharKeyMapper {
    private val virtualMap: KeyCharacterMap? by lazy {
        if (!isAndroidRuntime()) {
            null
        } else {
            try {
                KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
            } catch (e: KeyCharacterMap.UnavailableException) {
                logger?.debug(TAG, "KeyCharacterMap unavailable; using AsciiKeyMap fallback", e)
                null
            } catch (e: LinkageError) {
                logger?.debug(TAG, "KeyCharacterMap linkage unavailable; using AsciiKeyMap", e)
                null
            }
        }
    }

    override fun mapAsciiChar(ch: Char): List<KeyStroke>? = if (!AsciiKeyMap.isAsciiTypeable(ch)) {
        null
    } else {
        mapViaVirtualKeyboard(ch) ?: fallback.mapAsciiChar(ch)
    }

    private fun mapViaVirtualKeyboard(ch: Char): List<KeyStroke>? {
        val kcm = virtualMap
        val events = kcm?.getEvents(charArrayOf(ch))
        return events?.takeIf { it.isNotEmpty() }?.let(::convertKeyEvents)
    }

    private fun convertKeyEvents(events: Array<KeyEvent>): List<KeyStroke>? {
        val strokes = ArrayList<KeyStroke>(events.size)
        var valid = true
        for (event in events) {
            val action = when (event.action) {
                KeyEvent.ACTION_DOWN -> KeyAction.DOWN
                KeyEvent.ACTION_UP -> KeyAction.UP
                else -> null
            }
            if (action == null) {
                valid = false
                break
            }
            strokes.add(KeyStroke(action, event.keyCode, event.metaState))
        }
        return if (valid) strokes else null
    }

    private fun isAndroidRuntime(): Boolean =
        System.getProperty("java.vm.name")?.contains("Dalvik", ignoreCase = true) == true ||
            System.getProperty("java.runtime.name")?.contains("Android", ignoreCase = true) == true

    private companion object {
        const val TAG = "VirtualKcmMapper"
    }
}

/**
 * Routes `TEXT` packets: pure ASCII text is typed as key events via [CharKeyMapper]; any text
 * containing non-ASCII characters (or unmappable characters) is placed on the old phone's
 * clipboard and pasted via `KEYCODE_PASTE`. Never logs text contents.
 */
class TextInputProcessor(
    private val charKeyMapper: CharKeyMapper = VirtualKeyboardCharKeyMapper()
) {
    fun isPureAscii(text: String): Boolean = text.isNotEmpty() && text.all {
        AsciiKeyMap.isAsciiTypeable(it)
    }

    fun planAsciiKeyStrokes(text: String): List<KeyStroke>? {
        var result: List<KeyStroke>? = null
        if (isPureAscii(text)) {
            val strokes = ArrayList<KeyStroke>(text.length * 2)
            var allMapped = true
            for (ch in text) {
                val charStrokes = charKeyMapper.mapAsciiChar(ch)
                if (charStrokes.isNullOrEmpty()) {
                    allMapped = false
                    break
                }
                strokes.addAll(charStrokes)
            }
            if (allMapped) {
                result = strokes
            }
        }
        return result
    }

    fun injectText(
        text: String,
        injector: InputInjector,
        clipboard: ClipboardBackend?,
        onClipboardSet: (String) -> Unit = {}
    ): TextRoute {
        val strokes = planAsciiKeyStrokes(text)
        return if (strokes != null) {
            for (stroke in strokes) {
                injector.injectKey(
                    keyCode = stroke.keyCode,
                    action = stroke.action,
                    requireAllowList = false,
                    metaState = stroke.metaState
                )
            }
            TextRoute.ASCII_KEY_EVENTS
        } else if (clipboard == null || !clipboard.isSupported) {
            TextRoute.CLIPBOARD_UNAVAILABLE
        } else {
            onClipboardSet(text)
            if (!clipboard.setText(text)) {
                TextRoute.CLIPBOARD_UNAVAILABLE
            } else {
                injector.injectKey(
                    InputInjector.KEYCODE_PASTE,
                    KeyAction.DOWN,
                    requireAllowList = false
                )
                injector.injectKey(
                    InputInjector.KEYCODE_PASTE,
                    KeyAction.UP,
                    requireAllowList = false
                )
                TextRoute.CLIPBOARD_PASTE
            }
        }
    }
}
