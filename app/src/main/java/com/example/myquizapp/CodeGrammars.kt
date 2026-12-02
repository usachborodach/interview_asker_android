package com.example.myquizapp

import ca.blarg.prism4j.languages.Prism4jGrammarLocator
import io.noties.prism4j.GrammarImpl
import io.noties.prism4j.GrammarLocator
import io.noties.prism4j.PatternImpl
import io.noties.prism4j.Prism4j
import io.noties.prism4j.TokenImpl
import java.util.regex.Pattern

/**
 * Грамматики для подсветки блоков кода (Prism4j).
 *
 * Готовые грамматики (yaml, json, java, sql, c, clike, …) берём из
 * ca.blarg:prism4j-languages; bash и python написаны здесь, т.к. в этом
 * наборе их нет, а в ответах они встречаются чаще всего. Имена токенов
 * (comment/string/keyword/…) соответствуют соглашениям Prism, чтобы их
 * раскрашивал Prism4jThemeDefault.
 */
class CodeGrammars : GrammarLocator {

    private val delegate = Prism4jGrammarLocator()

    override fun grammar(prism4j: Prism4j, def: String): Prism4j.Grammar? {
        val name = ALIASES[def] ?: def
        return OWN[name] ?: delegate.grammar(prism4j, name)
    }

    override fun languages(): Set<String> =
        OWN.keys + ALIASES.keys + delegate.languages()

    private companion object {
        val OWN: Map<String, Prism4j.Grammar> = mapOf(
            "bash" to BASH,
            "python" to PYTHON,
        )

        val ALIASES: Map<String, String> = mapOf(
            "sh" to "bash",
            "shell" to "bash",
            "zsh" to "bash",
            "console" to "bash",
            "terminal" to "bash",
            "py" to "python",
            "python2" to "python",
            "python3" to "python",
            "yml" to "yaml",
        )
    }
}

// ─── Грамматики ─────────────────────────────────────────────────────────────

private const val DQ = "\""
private const val TRIPLE_DQ = "\"\"\""

private fun pattern(regex: String): Pattern = Pattern.compile(regex)

private fun token(name: String, vararg regexps: String) =
    TokenImpl(
        name,
        regexps.map { PatternImpl(pattern(it), false, false, null, null) },
    )

private val BASH: Prism4j.Grammar = GrammarImpl(
    "bash",
    listOf(
        // Порядок важен: токены применяются к тексту последовательно,
        // поэтому строки должны разбирать раньше комментариев
        // (иначе `#` внутри кавычек посчитается комментарием)
        token(
            "string",
            """'[^'\n]*'""",
            DQ + """(?:\\.|[^"\\\n])*""" + DQ,
            """\$'(?:\\.|[^'\\\n])*'""",
        ),
        token("comment", """#[^\n]*"""),
        token(
            "variable",
            """\$\{[^}\n]*\}""",
            """\$(?:[A-Za-z_][A-Za-z0-9_]*|[0-9@*?$!])""",
        ),
        token(
            "keyword",
            """\b(?:if|then|elif|else|fi|for|while|until|do|done|case|esac|select|in|function|return|break|continue|exit)\b""",
        ),
        token(
            "builtin",
            """\b(?:echo|printf|read|cd|pwd|export|unset|declare|local|source|alias|set|eval|exec|test|true|false|trap|wait)\b""",
        ),
        token(
            "function",
            """\b(?:kubectl|kubeadm|kubectl\w*|helm|docker|docker-compose|git|curl|wget|jq|grep|sed|awk|cat|head|tail|less|find|xargs|sort|uniq|wc|cut|chmod|chown|ln|cp|mv|rm|mkdir|touch|tar|gzip|dd|df|du|mount|ls|ps|kill|systemctl|journalctl|crontab|iptables|ip|ping|dig|openssl|apt|apt-get|dpkg|yum|dnf|pip|pip3|python3?|make|java|javac|go|terraform|nginx|mysql|psql|redis-cli|etcdctl|kustomize|istioctl|minikube|kind)\b""",
        ),
        token("url", """https?://\S+"""),
        token("number", """(?<![\w.])-?\d+(?:\.\d+)?\b"""),
        token("operator", """&&|\|\||[|&;]+"""),
    ),
)

private val PYTHON: Prism4j.Grammar = GrammarImpl(
    "python",
    listOf(
        // см. комментарий о порядке токенов в BASH
        token(
            "string",
            """[bBuUfFrR]{0,2}""" + TRIPLE_DQ + """[\s\S]*?""" + TRIPLE_DQ,
            """[bBuUfFrR]{0,2}'''[\s\S]*?'''""",
            """[bBuUfFrR]{0,2}(?:"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*')""",
        ),
        token("comment", """#[^\n]*"""),
        token("function", """@[A-Za-z_][\w.]*"""),
        token(
            "keyword",
            """\b(?:False|None|True|and|as|assert|async|await|break|class|continue|def|del|elif|else|except|finally|for|from|global|if|import|in|is|lambda|nonlocal|not|or|pass|raise|return|try|while|with|yield)\b""",
        ),
        token("constant", """\b(?:self|cls)\b"""),
        token(
            "builtin",
            """\b(?:abs|all|any|bin|bool|bytes|chr|dict|dir|enumerate|eval|filter|float|format|getattr|hash|hex|id|input|int|isinstance|iter|len|list|map|max|min|next|object|oct|open|ord|pow|print|range|repr|reversed|round|set|setattr|slice|sorted|str|sum|super|tuple|type|vars|zip)\b""",
        ),
        token(
            "class-name",
            """\b[A-Z][A-Za-z0-9_]*\b""",
        ),
        token(
            "number",
            """(?<![\w.])0[xX][0-9a-fA-F]+|(?<![\w.])0[bB][01]+|(?<![\w.])-?\d+(?:\.\d*)?(?:[eE][-+]?\d+)?\b""",
        ),
        token("operator", """//|\*\*|->|[-+*/%<>=!]=?|[|&^~]"""),
    ),
)
