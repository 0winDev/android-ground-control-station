package com.owindev.gcs.feature.mission

import android.content.res.Resources
import androidx.annotation.StringRes

/** A text still to be put in the operator's language, with [args] of its own, each a value or other [Words]. */
internal data class Words(@param:StringRes val id: Int, val args: List<Any> = emptyList())

// A few arguments: the copy a spread makes is nothing.
@Suppress("SpreadOperator")
internal fun Words.text(resources: Resources): String =
    resources.getString(id, *args.map { if (it is Words) it.text(resources) else it }.toTypedArray())
