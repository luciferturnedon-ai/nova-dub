package com.novadub.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.novadub.app.navigation.NavGroup
import com.novadub.app.navigation.StudioDestination
import com.novadub.app.state.StudioViewModel
import com.novadub.app.ui.screens.DashboardScreen
import com.novadub.app.ui.screens.DubbingWorkspaceScreen
import com.novadub.app.ui.screens.ExportSettingsScreen
import com.novadub.app.ui.screens.LanguageConfigScreen
import com.novadub.app.ui.screens.ModelManagerScreen
import com.novadub.app.ui.screens.MultiTrackTimelineScreen
import com.novadub.app.ui.screens.NewProjectScreen
import com.novadub.app.ui.screens.SettingsScreen
import com.novadub.app.ui.screens.TranscriptEditorScreen
import com.novadub.app.ui.screens.VideoImportScreen
import com.novadub.app.ui.screens.VideoPreviewScreen
import com.novadub.app.ui.screens.VoiceStudioScreen
import com.novadub.app.state.MultiEngineController
import com.novadub.app.ui.screens.MultiEngineSettingsSection
import com.novadub.app.ui.screens.TranslationComparisonDialog
import com.novadub.app.ui.screens.VoskComparisonCard
import com.novadub.app.ui.screens.VoskComparisonDialog
import com.novadub.core.designsystem.components.ErrorBanner
import com.novadub.core.designsystem.components.LoadingOverlay
import com.novadub.core.designsystem.components.PillBadge
import com.novadub.core.designsystem.theme.NovaDubTheme

@Composable
fun NovaDubApp(
    viewModel: StudioViewModel,
    multiEngineController: MultiEngineController? = null
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = StudioDestination.fromRoute(backStackEntry?.destination?.route)

    val uiState by viewModel.uiState.collectAsState()
    val projects by viewModel.projects.collectAsState()
    val activeProject by viewModel.activeProject.collectAsState()
    val transcript by viewModel.activeTranscript.collectAsState()
    val deletedSegments by viewModel.deletedSegments.collectAsState()
    val extractionState by viewModel.extractionState.collectAsState()
    val transcriptionState by viewModel.transcriptionState.collectAsState()
    val translationState by viewModel.translationState.collectAsState()
    val localizationStyle by viewModel.localizationStyle.collectAsState()
    val contextAwareEnabled by viewModel.contextAwareEnabled.collectAsState()
    val glossary by viewModel.activeGlossary.collectAsState()
    val characterMemory by viewModel.activeCharacterMemory.collectAsState()
    val asrSuggestions by viewModel.asrSuggestions.collectAsState()
    val regionalSuggestions by viewModel.regionalNormalizationSuggestions.collectAsState()
    val accentDetectionState by viewModel.accentDetectionState.collectAsState()
    val autoAccentEnabled by viewModel.autoAccentEnabled.collectAsState()
    val accentConfig by viewModel.accentConfig.collectAsState()
    val accentModels by viewModel.accentModels.collectAsState()
    val whisperModels by viewModel.whisperModels.collectAsState()
    val translationModels by viewModel.translationModels.collectAsState()
    val voiceAssignments by viewModel.activeVoiceAssignments.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val playbackState by viewModel.playbackState.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatus()
    }

    LaunchedEffect(activeProject?.id, activeProject?.sourceLanguage?.code, multiEngineController) {
        multiEngineController?.setActiveProject(
            projectId = activeProject?.id,
            sourceLanguageCode = activeProject?.sourceLanguage?.code ?: "en-US"
        )
    }

    val navigateTo: (StudioDestination) -> Unit = { dest ->
        if (dest != currentDestination) {
            navController.navigate(dest.route) {
                launchSingleTop = true
                restoreState = true
                popUpTo(StudioDestination.DASHBOARD.route) { saveState = true }
            }
            viewModel.recordScreenVisit(dest.route)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(NovaDubTheme.colors.canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        val isExpandedTablet = maxWidth >= 960.dp
        val isMediumTablet = maxWidth >= 600.dp && maxWidth < 960.dp
        val useSideRail = isExpandedTablet || isMediumTablet

        Scaffold(
            containerColor = NovaDubTheme.colors.canvas,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useSideRail) {
                    NavigationBar(containerColor = NovaDubTheme.colors.surfaceRail) {
                        StudioDestination.entries.filter { it.showInCompactBar }.forEach { dest ->
                            NavigationBarItem(
                                selected = currentDestination == dest,
                                onClick = { navigateTo(dest) },
                                icon = { Icon(dest.icon, contentDescription = dest.label) },
                                label = { Text(dest.shortLabel, maxLines = 1) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useSideRail) {
                    StudioNavigationRail(
                        current = currentDestination,
                        expanded = isExpandedTablet,
                        onSelect = navigateTo
                    )
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    uiState.errorMessage?.let { err ->
                        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            ErrorBanner(message = err, onDismiss = viewModel::clearError)
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = StudioDestination.DASHBOARD.route,
                        modifier = Modifier.weight(1f)
                    ) {
                        composable(StudioDestination.DASHBOARD.route) {
                            DashboardScreen(
                                projects = projects,
                                activeProjectId = uiState.activeProjectId,
                                showPhase1Banner = settings.showPhase1Notices,
                                isWideLayout = isExpandedTablet || isMediumTablet,
                                onNewProject = { navigateTo(StudioDestination.NEW_PROJECT) },
                                onImportVideo = { navigateTo(StudioDestination.VIDEO_IMPORT) },
                                onOpenModelManager = { navigateTo(StudioDestination.MODEL_MANAGER) },
                                onOpenProject = { project ->
                                    viewModel.selectProject(project.id)
                                    navigateTo(StudioDestination.DUBBING_WORKSPACE)
                                },
                                onPreviewProject = { project ->
                                    viewModel.selectProject(project.id)
                                    navigateTo(StudioDestination.VIDEO_PREVIEW)
                                },
                                onRenameProject = viewModel::renameProject,
                                onDuplicateProject = viewModel::duplicateProject,
                                onDeleteProject = viewModel::deleteProject
                            )
                        }

                        composable(StudioDestination.NEW_PROJECT.route) {
                            NewProjectScreen(
                                settings = settings,
                                draftVideoAsset = uiState.lastImportedPreviewAsset,
                                isWideLayout = useSideRail,
                                onPickVideo = { uri -> viewModel.importVideoForDraft(uri) },
                                onCreateProject = { title, desc, contentType, srcLang, register, mode, consent, res, asset ->
                                    viewModel.createProject(
                                        title = title,
                                        description = desc,
                                        contentType = contentType,
                                        sourceLanguage = srcLang,
                                        languageRegister = register,
                                        processingMode = mode,
                                        cloudConsentGranted = consent,
                                        targetResolution = res,
                                        videoAsset = asset
                                    ) { created ->
                                        if (created.hasSourceVideo) {
                                            navigateTo(StudioDestination.VIDEO_PREVIEW)
                                        } else {
                                            navigateTo(StudioDestination.VIDEO_IMPORT)
                                        }
                                    }
                                },
                                onCancel = { navigateTo(StudioDestination.DASHBOARD) }
                            )
                        }

                        composable(StudioDestination.VIDEO_IMPORT.route) {
                            VideoImportScreen(
                                activeProject = activeProject,
                                isWideLayout = useSideRail,
                                onImportUri = { uri -> viewModel.importVideoIntoActiveProject(uri) },
                                onVerifyHealth = viewModel::verifyActiveProjectVideoHealth,
                                onOpenPreview = { navigateTo(StudioDestination.VIDEO_PREVIEW) },
                                onOpenDashboard = { navigateTo(StudioDestination.DASHBOARD) }
                            )
                        }

                        composable(StudioDestination.VIDEO_PREVIEW.route) {
                            VideoPreviewScreen(
                                activeProject = activeProject,
                                playerController = viewModel.playerController,
                                playbackState = playbackState,
                                isWideLayout = isExpandedTablet,
                                onOpenDashboard = { navigateTo(StudioDestination.DASHBOARD) },
                                onOpenImport = { navigateTo(StudioDestination.VIDEO_IMPORT) },
                                onOpenWorkspace = { navigateTo(StudioDestination.DUBBING_WORKSPACE) },
                                onOpenLanguage = { navigateTo(StudioDestination.LANGUAGE_CONFIG) },
                                onOpenTranscript = { navigateTo(StudioDestination.TRANSCRIPT_EDITOR) },
                                onOpenExport = { navigateTo(StudioDestination.EXPORT) }
                            )
                        }

                        composable(StudioDestination.LANGUAGE_CONFIG.route) {
                            LanguageConfigScreen(
                                activeProject = activeProject,
                                isWideLayout = useSideRail,
                                onSave = viewModel::saveLanguageConfig,
                                onOpenDashboard = { navigateTo(StudioDestination.DASHBOARD) }
                            )
                        }

                        composable(StudioDestination.DUBBING_WORKSPACE.route) {
                            DubbingWorkspaceScreen(
                                activeProject = activeProject,
                                transcript = transcript,
                                voiceAssignments = voiceAssignments,
                                extractionState = extractionState,
                                transcriptionState = transcriptionState,
                                whisperModels = whisperModels,
                                pipelineRegistry = viewModel.pipelineRegistry,
                                playerController = viewModel.playerController,
                                playbackState = playbackState,
                                isWideLayout = isExpandedTablet,
                                onExtractAudio = viewModel::extractAudioForActiveProject,
                                onCancelExtraction = viewModel::cancelAudioExtraction,
                                onSelectWhisperModel = viewModel::selectWhisperModel,
                                onStartTranscription = { viewModel.startTranscriptionForActiveProject(replaceExisting = true) },
                                onCancelTranscription = viewModel::cancelTranscription,
                                onOpenDashboard = { navigateTo(StudioDestination.DASHBOARD) },
                                onOpenImport = { navigateTo(StudioDestination.VIDEO_IMPORT) },
                                onOpenTranscript = { navigateTo(StudioDestination.TRANSCRIPT_EDITOR) },
                                onOpenVoiceStudio = { navigateTo(StudioDestination.VOICE_STUDIO) },
                                onOpenTimeline = { navigateTo(StudioDestination.TIMELINE) },
                                onOpenExport = { navigateTo(StudioDestination.EXPORT) },
                                onOpenModelManager = { navigateTo(StudioDestination.MODEL_MANAGER) }
                            )
                        }

                        composable(StudioDestination.TRANSCRIPT_EDITOR.route) {
                            TranscriptEditorScreen(
                                activeProject = activeProject,
                                segments = transcript,
                                deletedSegments = deletedSegments,
                                extractionState = extractionState,
                                transcriptionState = transcriptionState,
                                translationState = translationState,
                                accentDetectionState = accentDetectionState,
                                autoAccentEnabled = autoAccentEnabled,
                                accentConfig = accentConfig,
                                asrSuggestions = asrSuggestions,
                                regionalSuggestions = regionalSuggestions,
                                whisperModels = whisperModels,
                                translationModels = translationModels,
                                currentPlaybackPositionMs = playbackState.currentPositionMs,
                                isWideLayout = useSideRail,
                                onExtractAudio = viewModel::extractAudioForActiveProject,
                                onCancelExtraction = viewModel::cancelAudioExtraction,
                                onSelectWhisperModel = viewModel::selectWhisperModel,
                                onSelectSourceLanguage = viewModel::setActiveSourceLanguage,
                                onToggleAutoAccent = viewModel::setAutoAccentEnabled,
                                onDetectAccent = { viewModel.detectAccentForActiveProject(forceRefresh = true) },
                                onCancelAccentDetection = viewModel::cancelAccentDetection,
                                onConfirmAccent = viewModel::confirmDetectedAccent,
                                onKeepAutoDetect = viewModel::keepAutoDetectAfterDetection,
                                onSaveAccentConfig = viewModel::updateAccentConfig,
                                onStartTranscription = { viewModel.startTranscriptionForActiveProject(replaceExisting = true) },
                                onCancelTranscription = viewModel::cancelTranscription,
                                onStartTranslation = viewModel::startTranslationForActiveProject,
                                onCancelTranslation = viewModel::cancelTranslation,
                                onApplyAsrCorrection = viewModel::applyApprovedAsrCorrection,
                                onDismissAsrSuggestion = viewModel::dismissAsrSuggestion,
                                onRevertAsrCorrection = viewModel::revertAsrCorrection,
                                onCompareSegment = if (multiEngineController != null) {
                                    { seg ->
                                        multiEngineController.compareSegment(
                                            target = seg,
                                            allSegments = transcript,
                                            glossary = glossary,
                                            characterMemory = characterMemory,
                                            style = localizationStyle
                                        )
                                    }
                                } else null,
                                voskComparisonContent = if (multiEngineController != null) {
                                    {
                                        val voskUiState by multiEngineController.voskComparisonState.collectAsState()
                                        val voskIds by multiEngineController.downloadedVoskIds.collectAsState()
                                        VoskComparisonCard(
                                            uiState = voskUiState,
                                            downloadedVoskIds = voskIds,
                                            hasProject = activeProject != null,
                                            hasWavReady = extractionState.extractedAsset != null,
                                            onSelectModel = multiEngineController::selectVoskComparisonModel,
                                            onStartCompare = {
                                                val proj = activeProject ?: return@VoskComparisonCard
                                                multiEngineController.startCompareWithVosk(
                                                    projectId = proj.id,
                                                    sourceLanguageCode = proj.sourceLanguage.code
                                                )
                                            },
                                            onCancelCompare = multiEngineController::cancelCompareWithVosk,
                                            onViewComparison = multiEngineController::openVoskComparisonDialog,
                                            onDeleteRecord = multiEngineController::deleteVoskComparison
                                        )
                                    }
                                } else null,
                                onOpenModelManager = { navigateTo(StudioDestination.MODEL_MANAGER) },
                                onAddOrUpdateSegment = viewModel::addOrUpdateSegment,
                                onDeleteSegment = viewModel::deleteSegment,
                                onRestoreSegment = viewModel::restoreDeletedSegment,
                                onRestoreLastDeleted = viewModel::restoreLastDeletedSegment,
                                onSeekTo = { ms ->
                                    viewModel.playerController.seekToWithUri(activeProject?.videoAsset?.uriString, ms)
                                    navigateTo(StudioDestination.VIDEO_PREVIEW)
                                },
                                onExportSrt = viewModel::exportSrtToUri,
                                onExportJson = viewModel::exportJsonToUri,
                                onOpenDashboard = { navigateTo(StudioDestination.DASHBOARD) }
                            )
                        }

                        composable(StudioDestination.VOICE_STUDIO.route) {
                            VoiceStudioScreen(
                                activeProject = activeProject,
                                assignments = voiceAssignments,
                                isWideLayout = useSideRail,
                                onAutoAssign = viewModel::autoAssignVoiceSlotsFromTranscript,
                                onSaveAssignment = viewModel::saveVoiceAssignment,
                                onDeleteAssignment = viewModel::deleteVoiceAssignment,
                                onOpenDashboard = { navigateTo(StudioDestination.DASHBOARD) }
                            )
                        }

                        composable(StudioDestination.TIMELINE.route) {
                            MultiTrackTimelineScreen(
                                activeProject = activeProject,
                                segments = transcript,
                                playbackState = playbackState,
                                isWideLayout = useSideRail,
                                onTogglePlay = { viewModel.playerController.togglePlayPause() },
                                onSeekTo = { ms -> viewModel.playerController.seekToWithUri(activeProject?.videoAsset?.uriString, ms) },
                                onOpenTranscript = { navigateTo(StudioDestination.TRANSCRIPT_EDITOR) },
                                onOpenDashboard = { navigateTo(StudioDestination.DASHBOARD) }
                            )
                        }

                        composable(StudioDestination.EXPORT.route) {
                            ExportSettingsScreen(
                                activeProject = activeProject,
                                appSettings = settings,
                                isWideLayout = useSideRail,
                                onSaveExportSettings = viewModel::saveExportSettings,
                                onPickOutputDestination = viewModel::setExportOutputUri,
                                onNotifyPlanned = viewModel::notifyPlannedFeature,
                                onOpenDashboard = { navigateTo(StudioDestination.DASHBOARD) }
                            )
                        }

                        composable(StudioDestination.MODEL_MANAGER.route) {
                            ModelManagerScreen(
                                whisperModels = whisperModels,
                                translationModels = translationModels,
                                accentModels = accentModels,
                                isWideLayout = useSideRail,
                                onDownloadModel = viewModel::downloadWhisperModel,
                                onCancelDownload = viewModel::cancelModelDownload,
                                onSelectModel = viewModel::selectWhisperModel,
                                onVerifyModel = viewModel::verifyWhisperModel,
                                onDeleteModel = viewModel::deleteWhisperModel,
                                onDownloadTranslationModel = viewModel::downloadTranslationModel,
                                onCancelTranslationDownload = viewModel::cancelTranslationModelDownload,
                                onDeleteTranslationModel = viewModel::deleteTranslationModel,
                                onImportAccentOnnx = viewModel::importAccentOnnxModel,
                                onSelectAccentModel = viewModel::selectAccentModel,
                                onDeleteAccentModel = viewModel::deleteAccentModel,
                                onNotifyPlanned = viewModel::notifyPlannedFeature
                            )
                        }

                        composable(StudioDestination.SETTINGS.route) {
                            SettingsScreen(
                                settings = settings,
                                isWideLayout = useSideRail,
                                onUpdateSettings = viewModel::updateSettings,
                                onClearCache = viewModel::clearTemporaryCache,
                                onResetSettings = viewModel::resetSettings,
                                multiEngineContent = if (multiEngineController != null) {
                                    {
                                        val selectedAsr by multiEngineController.selectedAsrEngine.collectAsState()
                                        val routingMode by multiEngineController.routingMode.collectAsState()
                                        val manualProvider by multiEngineController.manualProvider.collectAsState()
                                        val configs by multiEngineController.providerConfigs.collectAsState()
                                        val health by multiEngineController.healthResults.collectAsState()
                                        val rec by multiEngineController.recommendation.collectAsState()
                                        val sileroOk by multiEngineController.sileroInstalled.collectAsState()
                                        val voskIds by multiEngineController.downloadedVoskIds.collectAsState()
                                        MultiEngineSettingsSection(
                                            selectedAsrEngine = selectedAsr,
                                            routingMode = routingMode,
                                            manualProvider = manualProvider,
                                            providerConfigs = configs,
                                            healthResults = health,
                                            recommendation = rec,
                                            sileroVadInstalled = sileroOk,
                                            downloadedVoskIds = voskIds,
                                            onSelectAsrEngine = multiEngineController::selectAsrEngine,
                                            onSelectRoutingMode = multiEngineController::selectRoutingMode,
                                            onSelectManualProvider = multiEngineController::selectManualProvider,
                                            onSaveProviderConfig = multiEngineController::saveProviderConfig,
                                            onClearProviderKey = multiEngineController::clearProviderKey,
                                            onTestProvider = multiEngineController::testProvider,
                                            onImportSileroOnnx = multiEngineController::importSileroOnnx,
                                            onDeleteSileroOnnx = multiEngineController::deleteSileroOnnx,
                                            onDownloadVoskModel = multiEngineController::downloadVoskModel,
                                            onDeleteVoskModel = multiEngineController::deleteVoskModel
                                        )
                                    }
                                } else null
                            )
                        }
                    }
                }
            }
        }

        if (multiEngineController != null) {
            val compTarget by multiEngineController.comparisonTarget.collectAsState()
            val compEntries by multiEngineController.comparisonEntries.collectAsState()
            val compRunning by multiEngineController.isComparing.collectAsState()
            val targetSeg = compTarget
            if (targetSeg != null) {
                TranslationComparisonDialog(
                    segment = targetSeg,
                    entries = compEntries,
                    isRunning = compRunning,
                    onApproveTranslation = { approvedText ->
                        viewModel.addOrUpdateSegment(
                            existingId = targetSeg.id,
                            startMs = targetSeg.startMs,
                            endMs = targetSeg.endMs,
                            speakerLabel = targetSeg.speakerLabel,
                            sourceText = targetSeg.sourceText,
                            targetText = approvedText,
                            notes = targetSeg.notes
                        )
                        multiEngineController.dismissComparison()
                    },
                    onDismiss = multiEngineController::dismissComparison
                )
            }
            val voskUiState by multiEngineController.voskComparisonState.collectAsState()
            val activeVoskRecord = voskUiState.latestRecord
            if (voskUiState.isDialogVisible && activeVoskRecord != null) {
                VoskComparisonDialog(
                    record = activeVoskRecord,
                    history = voskUiState.history,
                    isWideLayout = useSideRail,
                    onSelectRecord = { rec -> multiEngineController.openVoskComparisonDialog(rec) },
                    onDismiss = multiEngineController::dismissVoskComparisonDialog
                )
            }
        }

        if (uiState.isLoading) {
            LoadingOverlay(message = uiState.loadingMessage)
        }
    }
}

@Composable
private fun StudioNavigationRail(
    current: StudioDestination,
    expanded: Boolean,
    onSelect: (StudioDestination) -> Unit
) {
    Surface(
        color = NovaDubTheme.colors.surfaceRail,
        modifier = Modifier
            .width(if (expanded) 224.dp else 74.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (expanded) 12.dp else 8.dp, vertical = 14.dp)
        ) {
            // Brand header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (expanded) 8.dp else 0.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(NovaDubTheme.colors.accentCyanDim),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = "NOVA DUB logo",
                        tint = NovaDubTheme.colors.accentCyan,
                        modifier = Modifier.size(22.dp)
                    )
                }
                if (expanded) {
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "NOVA DUB",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = NovaDubTheme.colors.textPrimary
                        )
                        Text(
                            text = "EN → TE Studio",
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaDubTheme.colors.accentAmber
                        )
                    }
                }
            }

            if (expanded) {
                Spacer(modifier = Modifier.height(6.dp))
                Box(modifier = Modifier.padding(horizontal = 8.dp)) {
                    PillBadge(
                        label = "Phase 3C · Local",
                        background = NovaDubTheme.colors.statusGreenDim,
                        foreground = NovaDubTheme.colors.statusGreen
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = NovaDubTheme.colors.border)
            Spacer(modifier = Modifier.height(10.dp))

            NavGroup.entries.forEach { group ->
                if (expanded) {
                    Text(
                        text = group.title.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = NovaDubTheme.colors.textMuted,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                StudioDestination.entries.filter { it.group == group }.forEach { dest ->
                    val selected = dest == current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                if (selected) NovaDubTheme.colors.accentCyanDim else Color.Transparent
                            )
                            .clickable { onSelect(dest) }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center
                    ) {
                        Icon(
                            imageVector = dest.icon,
                            contentDescription = dest.label,
                            tint = if (selected) NovaDubTheme.colors.accentCyan else NovaDubTheme.colors.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                        if (expanded) {
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = dest.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (selected) NovaDubTheme.colors.textPrimary else NovaDubTheme.colors.textSecondary,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                }
                if (expanded) {
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}
