package com.owindev.gcs.feature.mission

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Edits the [draft]'s name and geofence radius and saves it. [itemUnapplied] says an item's typed values wait. The
 * settings and an item are never open together, so [onOpen] closes the item: its row would scroll Save out of sight.
 */
internal class SettingsEditor(
    private val draft: RouteDraft,
    private val scope: CoroutineScope,
    private val itemUnapplied: () -> Boolean,
    private val onOpen: () -> Unit,
) {

    /** What is typed while the settings are open, `null` while they are closed. */
    var typed by mutableStateOf<TypedSettings?>(null)
        private set

    /** Whether something typed, here or for an item, waits. */
    val unapplied: Boolean get() = itemUnapplied() || typed?.unapplied == true

    /** Opens the settings, or closes them without what was not applied. */
    fun onToggle() {
        if (typed == null) open(TypedSettings()) else close()
    }

    fun close() {
        typed = null
    }

    fun onTyping(field: SettingField, text: String) {
        typed = typed?.with(field, text)
    }

    /** Applies the typed name and radius and closes the settings, or applies neither and says which were refused. */
    fun onApply() {
        val settings = typed ?: return
        val current = draft.state.value
        when (val result = settings.applyTo(current.name, current.route)) {
            is SettingsResult.Applied -> {
                typed = null
                draft.state.value = current.copy(name = result.name, route = result.route)
            }

            is SettingsResult.Refused -> typed = settings.copy(refused = result.fields)
        }
    }

    /**
     * Saves the route, asking for its name first if it has none. It is judged on what is typed and the draft now, never
     * on the screen's state, which can lag behind an Apply.
     */
    fun onSave() {
        if (unapplied) return
        val name = draft.state.value.name
        if (name == null) {
            askName()
        } else {
            scope.launch { draft.save(name) }
        }
    }

    /** Opens the settings on the name, as one still to be typed. */
    fun askName() = open(TypedSettings(refused = setOf(SettingField.NAME)))

    private fun open(settings: TypedSettings) {
        onOpen()
        typed = settings
    }
}
