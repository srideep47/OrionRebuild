package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Main-thread owner for the reviewed demo. The sheet can disappear while the task runs. */
internal class DemoWorkflow(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<WorkspaceUiState>,
    private val lastId: () -> String?,
    private val create: suspend () -> Project,
    private val test: suspend (Project) -> String,
) {
    private var job: Job? = null

    fun review(request: DemoRequest, previewProject: String? = null) {
        if (job != null || state.value.demo != null) return
        val id = if (request == DemoRequest.Resume) previewProject ?: lastId() else null
        val project = state.value.projects.firstOrNull { it.id == id }
        val missing = request == DemoRequest.Resume && project == null
        val message = if (missing) "No previous web demo found. Try Run web demo." else ""
        state.update { it.copy(demo = DemoProgress(request, project, message = message)) }
    }

    fun cancel() {
        val active = job
        if (active != null) active.cancel() else state.update { it.copy(demo = null) }
    }

    fun start(review: DemoProgress) {
        if (job != null || state.value.demo !== review || state.value.creating || review.digest != null) return
        if (review.request == DemoRequest.Resume && review.project == null) return
        val task = scope.launch(start = CoroutineStart.LAZY) {
            var project = review.project
            fun progress(message: String, running: Boolean = true, digest: String? = null) {
                state.update { it.copy(demo = DemoProgress(review.request, project, running, message, digest)) }
            }
            try {
                if (project == null) {
                    progress("Creating an offline web project")
                    state.update { it.copy(creating = true) }
                    try {
                        // Registration commits as one unit. Stop before running any JavaScript.
                        withContext(NonCancellable) { project = create() }
                    } finally {
                        state.update { it.copy(creating = false) }
                    }
                }
                ensureActive()
                progress("Project ready. Running four checks in Android WebView.")
                val digest = test(requireNotNull(project))
                ensureActive()
                progress("4/4 passed in Android WebView. Initial value, first click, second click and reset.", false, digest)
            } catch (e: CancellationException) {
                progress(if (project == null) "Cancelled." else "Stopped. The project is saved. Resume to run all checks again.", false)
                throw e
            } catch (e: Exception) {
                progress(e.message ?: "The web demo could not run.", false)
            }
        }
        job = task
        task.invokeOnCompletion { if (job === task) job = null }
        task.start()
    }
}
