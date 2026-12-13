package com.gymlog.app.ui.workout

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import com.gymlog.app.data.encodeExerciseIds
import com.gymlog.app.ui.common.WeightUnit
import com.gymlog.app.ui.common.LocalWeightDisplay
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.gymlog.app.data.CardioFixedDimension
import com.gymlog.app.data.ExerciseSet
import com.gymlog.app.data.ExerciseType
import com.gymlog.app.data.GymLogDatabase
import com.gymlog.app.data.SessionStatus
import com.gymlog.app.data.SetStatus
import com.gymlog.app.data.WorkoutSession
import com.gymlog.app.data.displayName
import com.gymlog.app.data.suggestWeight
import com.gymlog.app.service.RestTimerService
import com.gymlog.app.watch.PebbleBridge
import com.gymlog.app.watch.WatchProtocol
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActiveWorkoutScreen(
    workoutId: Long? = null,
    resumeSessionId: Long? = null,
    onFinish: () -> Unit,
    onDelete: () -> Unit = onFinish
) {
    val weightDisplay = LocalWeightDisplay.current
    val context = LocalContext.current
    val db = remember { GymLogDatabase.getDatabase(context) }
    val sessionDao = db.workoutSessionDao()
    val workoutDao = db.workoutDao()
    val exerciseDao = db.exerciseDao()
    val scope = rememberCoroutineScope()

    var sessionId by remember { mutableStateOf<Long?>(null) }
    val workoutState = remember { ActiveWorkoutState() }
    var isLoading by remember { mutableStateOf(true) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showFinishDialog by remember { mutableStateOf(false) }
    var setToDelete by remember { mutableStateOf<ExerciseSet?>(null) }
    var editingWorkout by remember { mutableStateOf(false) }

    // Rest timer state from service
    val timerState by RestTimerService.timerState.collectAsState()
    val showRestTimer = timerState.isRunning || (timerState.sessionId != null && timerState.remainingSeconds == 0)

    // Shared source of truth for the watch; the Pebble listener service can update it while
    // GymLog is backgrounded, so collecting it keeps the UI consistent on return.
    val activeStore by ActiveWorkoutStore.state.collectAsState()

    // Send the current set + rest timer to the watch. Reads the live timer (not the composed
    // snapshot) since this also runs from coroutines after a set edit.
    fun pushWatchContext() {
        val timer = RestTimerService.timerState.value
        val duration = if (timer.isRunning) timer.remainingSeconds else 0
        PebbleBridge.pushContext(context, ActiveWorkoutStore.state.value?.watchContext(weightDisplay.unit), duration, timer.isRunning)
    }

    fun editWorkout(edit: suspend (Long) -> Unit) {
        val id = sessionId ?: return
        if (editingWorkout) return
        editingWorkout = true
        scope.launch {
            try {
                edit(id)
                ActiveWorkoutStore.load(sessionDao, exerciseDao, id)
                pushWatchContext()
            } finally {
                editingWorkout = false
            }
        }
    }

    suspend fun removeLatestSet(id: Long, set: ExerciseSet) {
        sessionDao.updateExerciseOrder(id, workoutState.exercises.map { it.id }.encodeExerciseIds())
        sessionDao.deleteSet(set.id)
        workoutState.removeSet(set)
    }

    // Modal state
    var selectedSetInfo by remember { mutableStateOf<SelectedSetInfo?>(null) }

    // Notification permission (Android 13+)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* granted or not - in-app timer works regardless */ }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Initialize: either resume existing session or create new from workout
    LaunchedEffect(workoutId, resumeSessionId) {
        if (resumeSessionId != null) {
            // Resume existing session
            sessionId = resumeSessionId
            val sets = sessionDao.getSetsForSession(resumeSessionId)
            val exerciseIds = sets.map { it.exerciseId }.distinct()
            for (eid in exerciseIds) {
                val exercise = exerciseDao.getById(eid) ?: continue
                val exerciseSets = sets.filter { it.exerciseId == eid }
                workoutState.addExercise(exercise, exerciseSets)
            }
            isLoading = false
        } else if (workoutId != null) {
            // Check for existing in-progress session first
            val existingSession = sessionDao.getInProgressSession()
            if (existingSession != null) {
                sessionId = existingSession.id
                val existingSets = sessionDao.getSetsForSession(existingSession.id)
                val exerciseIds = existingSets.map { it.exerciseId }.distinct()
                for (eid in exerciseIds) {
                    val exercise = exerciseDao.getById(eid) ?: continue
                    val exerciseSets = existingSets.filter { it.exerciseId == eid }
                    workoutState.addExercise(exercise, exerciseSets)
                }
                isLoading = false
                return@LaunchedEffect
            }

            // Create new session from workout
            val workoutExercises = workoutDao.getExercisesForWorkout(workoutId)

            val newSessionId = sessionDao.insert(
                WorkoutSession(
                    workoutId = workoutId,
                    date = LocalDate.now(),
                    status = SessionStatus.IN_PROGRESS,
                    startedAt = Instant.now()
                )
            )
            sessionId = newSessionId

            for (te in workoutExercises) {
                val exercise = exerciseDao.getById(te.exerciseId) ?: continue
                val lastSet = sessionDao.getLastCompletedSet(te.exerciseId)

                // Compute suggested weight once per exercise
                val suggestedWeight: Double? = if (exercise.type == ExerciseType.WEIGHT) {
                    val lastSession = sessionDao.getLastSessionForExercise(te.exerciseId)
                    if (lastSession != null) {
                        val prevSets = sessionDao.getSetsForExercise(lastSession.id, te.exerciseId).filterNot { it.isWarmup }
                        suggestWeight(prevSets, lastSession.date, incrementKg = exercise.weightIncrementKg) ?: te.targetWeightKg
                    } else {
                        te.targetWeightKg
                    }
                } else null

                val sets = mutableListOf<ExerciseSet>()
                for (setNum in 1..te.targetSets) {
                    val set = if (exercise.type == ExerciseType.WEIGHT) {
                        ExerciseSet(
                            sessionId = newSessionId,
                            exerciseId = exercise.id,
                            setNumber = setNum,
                            weightKg = suggestedWeight,
                            repsCompleted = te.targetReps,
                            status = SetStatus.PENDING
                        )
                    } else if (exercise.cardioFixedDimension != null) {
                        // New-style cardio: only pre-fill the variable dimension
                        when (exercise.cardioFixedDimension) {
                            CardioFixedDimension.DISTANCE -> ExerciseSet(
                                sessionId = newSessionId,
                                exerciseId = exercise.id,
                                setNumber = setNum,
                                durationSec = lastSet?.durationSec,
                                status = SetStatus.PENDING
                            )
                            CardioFixedDimension.TIME -> ExerciseSet(
                                sessionId = newSessionId,
                                exerciseId = exercise.id,
                                setNumber = setNum,
                                distanceM = lastSet?.distanceM,
                                status = SetStatus.PENDING
                            )
                        }
                    } else {
                        // Legacy cardio
                        ExerciseSet(
                            sessionId = newSessionId,
                            exerciseId = exercise.id,
                            setNumber = setNum,
                            distanceM = lastSet?.distanceM ?: te.targetDistanceM,
                            durationSec = lastSet?.durationSec ?: te.targetDurationSec,
                            status = SetStatus.PENDING
                        )
                    }
                    val insertedId = sessionDao.insertSet(set)
                    sets.add(set.copy(id = insertedId))
                }
                workoutState.addExercise(exercise, sets)
            }
            isLoading = false
        }
    }

    // Load the shared store once the session's sets are in the DB (isLoading == false),
    // keep the visible sets in sync with it (so a watch-made completion appears on return),
    // and push context/timer to the watch on meaningful timer transitions - keyed on
    // isRunning/endTimeMs, not per-tick, so the watch gets one message per rest.
    LaunchedEffect(isLoading, sessionId) {
        if (!isLoading) sessionId?.let {
            ActiveWorkoutStore.load(sessionDao, exerciseDao, it)
            val running = timerState.isRunning
            val duration = if (running) timerState.remainingSeconds else 0
            PebbleBridge.pushContext(context, ActiveWorkoutStore.state.value?.watchContext(weightDisplay.unit), duration, running)
        }
    }
    LaunchedEffect(activeStore) {
        activeStore?.let { workoutState.syncFrom(it.orderedSets) }
    }
    LaunchedEffect(activeStore?.orderedSets?.map { it.id }, activeStore?.session?.skippedExercises, weightDisplay.unit) {
        if (sessionId != null) pushWatchContext()
    }

    setToDelete?.let { set ->
        AlertDialog(
            onDismissRequest = { setToDelete = null },
            title = { Text("Delete latest set?") },
            text = { Text("This will remove the logged weight and reps for this set.") },
            confirmButton = {
                TextButton(onClick = {
                    setToDelete = null
                    editWorkout { id -> removeLatestSet(id, set) }
                }) { Text("Delete set") }
            },
            dismissButton = {
                TextButton(onClick = { setToDelete = null }) { Text("Cancel") }
            }
        )
    }
    LaunchedEffect(timerState.isRunning, timerState.endTimeMs) {
        if (sessionId == null) return@LaunchedEffect
        pushWatchContext()
    }

    if (showFinishDialog) {
        AlertDialog(
            onDismissRequest = { showFinishDialog = false },
            title = { Text("Finish workout?") },
            text = { Text("Mark this workout as complete.") },
            confirmButton = {
                TextButton(onClick = {
                    showFinishDialog = false
                    RestTimerService.stop(context)
                    ActiveWorkoutStore.clear()
                    scope.launch {
                        sessionId?.let { sid ->
                            val session = sessionDao.getById(sid)
                            if (session != null) {
                                sessionDao.update(
                                    session.copy(
                                        status = SessionStatus.COMPLETED,
                                        completedAt = Instant.now()
                                    )
                                )
                            }
                        }
                        onFinish()
                    }
                }) { Text("Finish") }
            },
            dismissButton = {
                TextButton(onClick = { showFinishDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete workout?") },
            text = { Text("This will permanently delete this workout and all its sets.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    RestTimerService.stop(context)
                    ActiveWorkoutStore.clear()
                    scope.launch {
                        sessionId?.let { sessionDao.deleteById(it) }
                        onDelete()
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Wrap Scaffold in a Box so the modal can overlay everything
    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Workout") },
                    actions = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            WeightUnit.entries.forEach { unit ->
                                FilterChip(
                                    selected = weightDisplay.unit == unit,
                                    onClick = { weightDisplay.select(unit) },
                                    label = { Text(if (unit == WeightUnit.POUNDS) "lbs" else "Plates") }
                                )
                            }
                        }
                        IconButton(onClick = { showDeleteDialog = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete workout")
                        }
                    }
                )
            },
            bottomBar = {
                Column {
                    if (showRestTimer) {
                        RestTimerBottomBar(
                            remainingSeconds = timerState.remainingSeconds,
                            totalSeconds = timerState.totalSeconds,
                            onExtend = {
                                RestTimerService.extend(context, 90)
                            },
                            onDismiss = {
                                RestTimerService.stop(context)
                            }
                        )
                    }
                    Surface(tonalElevation = 3.dp) {
                        Button(
                            onClick = { showFinishDialog = true },
                            // This bar replaces the app's bottom nav here, so it has to keep
                            // clear of the system navigation bar itself (edge-to-edge).
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(16.dp),
                            enabled = sessionId != null && !editingWorkout
                        ) {
                            Text("Finish Workout")
                        }
                    }
                }
            }
        ) { padding ->
            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
                return@Scaffold
            }

            LazyColumn(
                modifier = Modifier.padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (weightDisplay.unit == WeightUnit.PLATES) {
                    item { Text("1 plate = 45 lb · total load") }
                }
                items(
                    items = workoutState.exercises,
                    key = { it.id }
                ) { exercise ->
                    val sets = workoutState.getExerciseSets(exercise.id)
                        ?: return@items
                    val order = workoutState.exercises.map { it.id }
                    val position = order.indexOf(exercise.id)
                    val skippedIds = activeStore?.session?.skippedExerciseIds.orEmpty()

                    fun moveExercise(offset: Int) {
                        val destination = position + offset
                        if (destination !in order.indices) return
                        val reordered = order.toMutableList().apply {
                            add(destination, removeAt(position))
                        }
                        editWorkout { id ->
                            sessionDao.updateExerciseOrder(id, reordered.encodeExerciseIds())
                            workoutState.reorderExercises(reordered)
                        }
                    }

                    CompactExerciseCard(
                        exercise = exercise,
                        sets = sets,
                        skipped = exercise.id in skippedIds,
                        onToggleSkip = {
                            val updated = if (exercise.id in skippedIds) {
                                skippedIds - exercise.id
                            } else {
                                skippedIds + exercise.id
                            }
                            editWorkout { id ->
                                sessionDao.updateSkippedExercises(id, updated.encodeExerciseIds())
                            }
                        },
                        onMoveUp = if (position > 0) ({ moveExercise(-1) }) else null,
                        onMoveDown = if (position < order.lastIndex) ({ moveExercise(1) }) else null,
                        onRemoveLatest = { isWarmup ->
                            if (sets.size > 1) {
                                sets.lastOrNull { it.isWarmup == isWarmup }?.let { latest ->
                                    if (latest.status == SetStatus.PENDING) {
                                        editWorkout { id -> removeLatestSet(id, latest) }
                                    } else {
                                        setToDelete = latest
                                    }
                                }
                            }
                        },
                        onSetTapped = { setIndex, set ->
                            selectedSetInfo = SelectedSetInfo(
                                exerciseId = exercise.id,
                                setIndex = setIndex,
                                setNumber = sets.take(setIndex + 1).count { it.isWarmup == set.isWarmup },
                                set = set,
                                exerciseName = exercise.displayName()
                            )
                        },
                        onWeightChangedForAll = { change ->
                            editWorkout {
                                workoutState.getExerciseSetsCopy(exercise.id).forEachIndexed { index, set ->
                                    if (!set.isWarmup) {
                                        val updated = set.copy(weightKg = ((set.weightKg ?: 0.0) + change).coerceAtLeast(0.0))
                                        sessionDao.updateSet(updated)
                                        workoutState.updateSet(exercise.id, index, updated)
                                    }
                                }
                            }
                        },
                        onSetUpdated = { setIndex, updatedSet ->
                            workoutState.updateSet(exercise.id, setIndex, updatedSet)
                            scope.launch { sessionDao.updateSet(updatedSet) }
                            ActiveWorkoutStore.applyExternalSetUpdate(updatedSet)
                            if (updatedSet.status != SetStatus.PENDING) {
                                sessionId?.let { RestTimerService.start(context, 90, it) }
                            } else {
                                // Timer transitions push on their own; plain edits (reps/weight) don't.
                                pushWatchContext()
                            }
                        },
                        onAddSet = { isWarmup ->
                            editWorkout { id ->
                                val currentSets = workoutState.getExerciseSetsCopy(exercise.id)
                                val lastSet = currentSets.lastOrNull { it.isWarmup == isWarmup }
                                val newSet = if (exercise.cardioFixedDimension != null) {
                                    // New-style cardio: only copy the variable dimension
                                    when (exercise.cardioFixedDimension) {
                                        CardioFixedDimension.DISTANCE -> ExerciseSet(
                                            sessionId = id,
                                            exerciseId = exercise.id,
                                            setNumber = (currentSets.maxOfOrNull { it.setNumber } ?: 0) + 1,
                                            durationSec = lastSet?.durationSec,
                                            status = SetStatus.PENDING
                                        )
                                        CardioFixedDimension.TIME -> ExerciseSet(
                                            sessionId = id,
                                            exerciseId = exercise.id,
                                            setNumber = (currentSets.maxOfOrNull { it.setNumber } ?: 0) + 1,
                                            distanceM = lastSet?.distanceM,
                                            status = SetStatus.PENDING
                                        )
                                    }
                                } else {
                                    // Weight or legacy cardio
                                    ExerciseSet(
                                        sessionId = id,
                                        exerciseId = exercise.id,
                                        setNumber = (currentSets.maxOfOrNull { it.setNumber } ?: 0) + 1,
                                        isWarmup = isWarmup,
                                        weightKg = lastSet?.weightKg,
                                        repsCompleted = lastSet?.repsCompleted,
                                        distanceM = lastSet?.distanceM,
                                        durationSec = lastSet?.durationSec,
                                        status = SetStatus.PENDING
                                    )
                                }
                                val insertedId = sessionDao.insertSet(newSet)
                                workoutState.addSet(exercise.id, newSet.copy(id = insertedId))
                            }
                        }
                    )
                }
            }
        }

        // Modal overlay - outside Scaffold so it covers everything
        selectedSetInfo?.let { info ->
            SetCompletionModal(
                info = info,
                onComplete = { updatedSet ->
                    workoutState.updateSet(info.exerciseId, info.setIndex, updatedSet)
                    scope.launch { sessionDao.updateSet(updatedSet) }
                    ActiveWorkoutStore.applyExternalSetUpdate(updatedSet)

                    if (info.set.status == SetStatus.PENDING) {
                        sessionId?.let { RestTimerService.start(context, 90, it) }
                    } else {
                        pushWatchContext()
                    }

                    selectedSetInfo = null
                },
                onDismiss = { selectedSetInfo = null }
            )
        }
    }
}
