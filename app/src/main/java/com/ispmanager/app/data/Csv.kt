package com.ispmanager.app.data

import java.time.LocalDate

data class ImportRow(
    val name: String,
    val phone: String,
    val username: String,
    val password: String,
    val profile: String,
    val sector: Int?,
    val dishIp: String,
    val day: Int?,
    val fee: Double?,
    val paid: Boolean?,
    val dishMac: String = ""
)

object Csv {
    const val TEMPLATE =
        "name,phone,username,password,profile,sector,dish_ip,day,fee,paid\n" +
            "Ahmed Ali,0933123456,ahmed.ali,pass123,8M,2,10.10.1.5,15,15,yes\n"

    private fun quote(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == ';' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    private fun splitLine(line: String, delim: Char): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> inQuotes = !inQuotes
                !inQuotes && c == delim -> { out += cur.toString().trim(); cur.setLength(0) }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString().trim()
        return out
    }

    /** Returns the rows it could read and one message for every line it had to skip. */
    fun parse(text: String): Pair<List<ImportRow>, List<String>> {
        val lines = text.replace("﻿", "").lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList<ImportRow>() to listOf("The file is empty.")

        val delim = listOf(',', ';', '\t').maxByOrNull { d -> lines.first().count { it == d } } ?: ','
        val first = splitLine(lines.first(), delim).map { it.lowercase() }
        val hasHeader = "username" in first
        val columns = if (hasHeader) first
        else listOf("name", "phone", "username", "password", "profile", "sector", "dish_ip", "day", "fee", "paid")
        val body = if (hasHeader) lines.drop(1) else lines

        val rows = mutableListOf<ImportRow>()
        val errors = mutableListOf<String>()
        body.forEachIndexed { index, line ->
            val lineNo = index + if (hasHeader) 2 else 1
            val cells = splitLine(line, delim)
            fun get(vararg names: String): String {
                for (n in names) {
                    val i = columns.indexOf(n)
                    if (i >= 0 && i < cells.size) return cells[i]
                }
                return ""
            }
            val username = get("username", "user")
            val password = get("password", "pass")
            val profile = get("profile", "speed")
            when {
                username.isBlank() -> errors += "Line $lineNo: no username."
                password.isBlank() -> errors += "Line $lineNo ($username): no password."
                profile.isBlank() -> errors += "Line $lineNo ($username): no profile."
                else -> rows += ImportRow(
                    name = get("name", "full_name"),
                    phone = get("phone"),
                    username = username,
                    password = password,
                    profile = profile,
                    sector = get("sector").toIntOrNull(),
                    dishIp = get("dish_ip", "dish", "ap"),
                    day = get("day").toIntOrNull()?.coerceIn(1, 28),
                    fee = get("fee").toDoubleOrNull(),
                    dishMac = CommentCodec.normalizeMac(get("dish_mac", "mac")),
                    paid = when (get("paid").lowercase()) {
                        "yes", "paid", "1", "true" -> true
                        "no", "unpaid", "0", "false" -> false
                        else -> null
                    }
                )
            }
        }
        return rows to errors
    }

    fun export(subs: List<Subscriber>, today: LocalDate = LocalDate.now()): String {
        val sb = StringBuilder("name,phone,username,password,profile,sector,dish_ip,day,fee,paid,disabled,payments,dish_mac\n")
        for (s in subs) {
            val i = s.info
            val paid = when (i.isPaid(today.year, today.monthValue)) { true -> "yes"; false -> "no"; null -> "" }
            sb.append(
                listOf(
                    i.name, i.phone, s.username, "", s.profile,
                    i.sector?.toString().orEmpty(), i.dishIp, i.day?.toString().orEmpty(),
                    i.fee?.let { CommentCodec.fmtFee(it) }.orEmpty(), paid,
                    if (s.disabled) "yes" else "no", s.rawComment.substringAfter("|", "").substringAfter("|", ""),
                    i.dishMac
                ).joinToString(",") { quote(it) }
            ).append('\n')
        }
        return sb.toString()
    }
}
