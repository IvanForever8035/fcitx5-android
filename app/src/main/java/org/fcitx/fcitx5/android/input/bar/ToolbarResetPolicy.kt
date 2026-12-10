/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum

enum class ToolbarResetPolicy(override val stringRes: Int) : ManagedPreferenceEnum {
    Never(R.string.toolbar_reset_policy_never),
    OnProgramChange(R.string.toolbar_reset_policy_on_program_change),
    OnFocus(R.string.toolbar_reset_policy_on_focus),
}
