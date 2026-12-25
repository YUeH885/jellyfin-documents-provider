package arne.jellyfindocumentsprovider.common

import android.content.Context
import android.content.SharedPreferences

internal val Context.preferences: SharedPreferences
    get() = getSharedPreferences("${packageName}_preferences", Context.MODE_PRIVATE)
