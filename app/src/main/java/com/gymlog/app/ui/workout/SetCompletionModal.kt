package com.gymlog.app.ui.workout

import com.gymlog.app.ui.common.LocalWeightDisplay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gymlog.app.data.ExerciseSet
import com.gymlog.app.data.SetStatus

data class SelectedSetInfo(
    val exerciseId: Long,
    val setIndex: Int,
    val setNumber: Int,
    val set: ExerciseSet,
    val exerciseName: String
)

@Composable
fun SetCompletionModal(
    info: SelectedSetInfo,
    onComplete: (ExerciseSet) -> Unit,
    onDismiss: () -> Unit
) {
    val unit = LocalWeightDisplay.current.unit
    var weightText by rememberSaveable(info.set.id, unit) {
        mutableStateOf(info.set.weightKg?.let(unit::input).orEmpty())
    }
    var repsText by rememberSaveable(info.set.id) {
        mutableStateOf(info.set.repsCompleted?.toString().orEmpty())
    }
    var status by rememberSaveable(info.set.id) {
        mutableStateOf(info.set.status.takeUnless { it == SetStatus.PENDING } ?: SetStatus.EASY)
    }

    val weight = unit.parse(weightText)
    val reps = repsText.trim().toIntOrNull()?.takeIf { it >= 0 }
    val setType = if (info.set.isWarmup) "Warm-up set" else "Working set"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(info.exerciseName) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("$setType ${info.setNumber}")
                OutlinedTextField(
                    value = weightText,
                    onValueChange = { weightText = it },
                    label = { Text("Weight (${unit.label})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = weightText.isNotBlank() && weight == null,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = repsText,
                    onValueChange = { repsText = it },
                    label = { Text("Reps") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    isError = repsText.isNotBlank() && reps == null,
                    modifier = Modifier.fillMaxWidth()
                )
                listOf(
                    SetStatus.EASY to "Easy",
                    SetStatus.HARD to "Hard",
                    SetStatus.PARTIAL to "Incomplete"
                ).forEach { (option, label) ->
                    FilterChip(
                        selected = status == option,
                        onClick = { status = option },
                        label = { Text(label) }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = weight != null && reps != null &&
                    (reps > 0 || status == SetStatus.PARTIAL),
                onClick = {
                    val savedWeight = info.set.weightKg?.takeIf { unit.input(it) == weightText } ?: weight
                    onComplete(info.set.copy(weightKg = savedWeight, repsCompleted = reps, status = status))
                }
            ) {
                Text("Save set")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
