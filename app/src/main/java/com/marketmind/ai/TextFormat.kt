package com.marketmind.ai

import kotlin.math.abs

fun String.num(): Double? = replace(",", "").trim().toDoubleOrNull()
fun money(v: Double) = "₹%,.2f".format(v)
fun signedMoney(v: Double) = "${if (v >= 0) "+" else "-"}₹%,.2f".format(abs(v))
