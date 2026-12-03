package com.mastersoft.velocast.designsystem.components

import androidx.compose.runtime.Immutable

/**
 * Selectable item rendered inside [ChoiceRow].
 */
@Immutable
data class ChoiceOption<T>(val value: T, val label: String, val supportingText: String? = null)
