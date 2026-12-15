package com.example.core.common

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.core.model.AppLanguage

@Immutable
interface AppStrings {
    val languageName: String
    // Common
    val back: String
    val cancel: String
    val save: String
    val close: String
    val dismiss: String
    val confirm: String
    val refresh: String
    val delete: String
    val create: String
    val details: String
    val open: String
    // Top Bar & Overflow Menu
    val openProjectExplorer: String
    val saveFile: String
    val webPreview: String
    val sourceControl: String
    val toggleBottomPanel: String
    val moreOptions: String
    val switchWorkspace: String
    val repositoryManager: String
    val gitAccountsCredentials: String
    val backupRestore: String
    val languageServicesLsp: String
    val optionalLinuxRuntime: String
    val settings: String
    // Workspace status
    val workspaceSafLabel: String
    val workspaceAndroidDataLabel: String
    val workspaceInternalLabel: String
    val branchPrefix: String
    // Workspace Picker Dialog
    val workspacePickerTitle: String
    val workspacePickerSubtitle: String
    val workspaceTypeInternalTitle: String
    val workspaceTypeInternalDesc: String
    val workspaceTypeExternalTitle: String
    val workspaceTypeExternalDesc: String
    val externalChooseModeTitle: String
    val externalAndroidDataTitle: String
    val externalAndroidDataDesc: String
    val externalManualOutsideTitle: String
    val externalManualOutsideDesc: String
    val activePathLabel: String
    val openOrSeedAndroidDataBtn: String
    val chooseManualSafFolderBtn: String
    val useInternalStorageBtn: String
    val existingProjectsInLocation: String
    val newProjectInLocation: String
    val noProjectsInLocation: String
    val externalUnavailableError: String
    // Explorer & Editor
    val searchFilesHint: String
    val newFile: String
    val newFolder: String
    val newProject: String
    val safFolder: String
    val importSafToInternal: String
    val emptyWorkspaceTitle: String
    val emptyWorkspaceBody: String
    val explorerLabel: String
    val gitLabel: String
    val cloneLabel: String
    val unsavedChangesTitle: String
    val unsavedChangesPrompt: String
    val saveAndClose: String
    val discard: String
    val findHint: String
    val replaceHint: String
    val replace: String
    val replaceAll: String
    val terminalTab: String
    val consoleTab: String
    val problemsTab: String
    val hidePanel: String
    val terminalPlaceholder: String
    val runCommand: String
    val openLspManager: String
    val noLspProblemsMessage: String
    val activeLspProblemsMessage: String
    // Settings
    val appearanceSection: String
    val appLanguageLabel: String
    val appLanguageSubtitle: String
    val themeLabel: String
    val themeDark: String
    val themeLight: String
    val themeSystem: String
    val dynamicColorsTitle: String
    val dynamicColorsSubtitle: String
    val workspaceStorageSection: String
    val currentWorkspaceLocation: String
    val chooseWorkspaceBtn: String
    val codeEditorSection: String
    val editorFontSize: String
    val editorFontFamily: String
    val tabSizeLabel: String
    val spacesSuffix: String
    val wordWrapTitle: String
    val wordWrapSubtitle: String
    val lineNumbersTitle: String
    val lineNumbersSubtitle: String
    val minimapTitle: String
    val minimapSubtitle: String
    val autoSaveTitle: String
    val autoSaveSubtitle: String
    val autoCloseBracketsTitle: String
    val autoCloseBracketsSubtitle: String
    val autocompleteTitle: String
    val autocompleteSubtitle: String
    val terminalPreviewSection: String
    val terminalFontSize: String
    val previewJsTitle: String
    val previewJsSubtitle: String
    val previewReloadTitle: String
    val previewReloadSubtitle: String
    val gitIdentitySection: String
    val gitIdentityHint: String
    val defaultSubdirLabel: String
    val githubClientIdLabel: String
    val accountsModulesSection: String
    val accountsRowSubtitle: String
    val lspRowSubtitle: String
    val linuxRowSubtitle: String
    val backupRowSubtitle: String
    val appInfoSection: String
    val appInfoSubtitle: String
    // LSP Manager
    val lspTitle: String
    val lspOverviewBanner: String
    val lspLocalFeaturesNote: String
    val lspRescanBtn: String
    val lspRescanDone: String
    val lspStatusReady: String
    val lspStatusBlocked: String
    val lspWhyBlockedTitle: String
    val lspWhyCannotEnableBtn: String
    val lspConfigureBtn: String
    val lspLaunchCommandLabel: String
    val lspStoragePathLabel: String
    val lspDialogTitlePrefix: String
    val lspDialogWhyLabel: String
    val lspDialogHowLabel: String
    val lspDialogOfflineWorkingLabel: String
    val lspDialogOfflineWorkingBody: String
    val lspBlockedBannerMessage: String
    // Clone Destination Picker
    val cloneTitle: String
    val cloneWorkspaceChoiceLabel: String
    val cloneInternalOption: String
    val cloneExternalAppDataOption: String
    val cloneExternalSafOption: String
    val cloneInternalDesc: String
    val cloneExternalAppDataDesc: String
    val cloneExternalSafDesc: String
    val cloneParentSubfolderLabel: String
    val clonePickSafFolderBtn: String
    val cloneChangeSafFolderBtn: String
    val cloneNoSafFolderSelected: String
    val cloneSelectedSafFolderPrefix: String
    val cloneCreateSubfolderInSaf: String
    val cloneOpenAfterModeLabel: String
    val cloneOpenSafDirectly: String
    val cloneOpenInternalGitCopy: String
    val cloneDestinationPreviewLabel: String
    // LSP Marketplace
    val lspMarketplaceSubtitle: String
    val lspSearchPlaceholder: String
    val lspFilterAll: String
    val lspFilterInstalled: String
    val lspFilterActive: String
    val lspLanguageNameLabel: String
    val lspServerNameLabel: String
    val lspDownloadSizeLabel: String
    val lspInstalledSizeLabel: String
    val lspRequiredRuntimeLabel: String
    val lspAndroidCompatLabel: String
    val lspCompatFull: String
    val lspCompatBridged: String
    val lspCompatExperimental: String
    val lspInstallBtn: String
    val lspUpdateBtn: String
    val lspUninstallBtn: String
    val lspEnableBtn: String
    val lspDisableBtn: String
    val lspInstallingBtn: String
    val lspInstalledCountBadge: String
    val lspEnabledCountBadge: String
    val lspVersionLabel: String
    val lspUpdateAvailableLabel: String
    val lspCustomPackageUrlLabel: String
    val lspNoPackagesMatch: String
    val lspProblemsLineColFormat: String
    // 5-Level Terminal Manager
    val terminalLevelsTitle: String
    val terminalLevelsSubtitle: String
    val terminalActiveLevelBadge: String
    val terminalInstalledLevelBadge: String
    val terminalNotInstalledBadge: String
    val terminalIncludedToolsLabel: String
    val terminalStorageFootprintLabel: String
    val terminalArchiveUrlOptionalLabel: String
    val terminalInstallLevelBtn: String
    val terminalActivateLevelBtn: String
    val terminalUninstallLevelBtn: String
    val terminalBuiltInBadge: String
    val terminalOpenLevelManagerBtn: String
    val terminalLevelSwitchShort: String
    val terminalRuntimeStorageLabel: String
    // Terminal Update/Repair & Package Manager (pkg)
    val terminalUpdateLevelBtn: String
    val terminalRepairLevelBtn: String
    val terminalLevelsTabLabel: String
    val terminalPkgTabLabel: String
    val pkgRepoSubtitle: String
    val pkgUpdateRepoBtn: String
    val pkgUpgradeAllBtn: String
    val pkgSearchPlaceholder: String
    val pkgRepairBtn: String
    val pkgIsolatedNotice: String
    val pkgBrokenBadge: String
    // LSP Runtime States & Logs
    val lspRuntimeStatusLabel: String
    val lspRestartBtn: String
    val lspRepairBtn: String
    val lspLogsBtn: String
    val lspProcessesBtn: String
    val lspLogsTitle: String
    val lspNoLogsMsg: String
    // Project Manager & External Workspace Bridge
    val projectManageTitle: String
    val projectRenameBtn: String
    val projectRelocateBtn: String
    val projectOpenFolderBtn: String
    val projectRemoveFromListBtn: String
    val projectDeletePermanentlyBtn: String
    val projectDeleteConfirmTitle: String
    val projectDeleteConfirmBody: String
    val projectRelocateTitle: String
    val projectPathCopiedMsg: String
    val safGitBridgeLabel: String
    // Sidebar System Filter
    val systemFilterLabel: String
    val systemInternalTab: String
    val systemExternalTab: String
    val systemCustomTab: String
    val addCustomFolderBtn: String
    val noProjectsInSystemMode: String
    // Dual Termux Terminal & Session Copy
    val openTermuxTerminal: String
    val termuxTitle: String
    val fullscreenMode: String
    val halfScreenMode: String
    val termuxPlaceholder: String
    val copyAllBtn: String
    val copySelectedBtn: String
    val selectAllBtn: String
    val clearSelectionBtn: String
    val selectedCountFormat: String
    val copiedAllMsg: String
    val copiedSelectedFormat: String
    val dragToResizeCd: String
    val setupSharedStorageCd: String
    val minimizePanel: String
    val terminalOnLabel: String
    // Storage & File Access Settings
    val storageAccessSection: String
    val allFilesAccessTitle: String
    val allFilesAccessGrantedDesc: String
    val allFilesAccessMissingDesc: String
    val grantAllFilesAccessBtn: String
    val linkedSafRootsLabel: String
    val linkSafFolderBtn: String
}

object EnglishStrings : AppStrings {
    override val languageName = "English"
    override val back = "Back"
    override val cancel = "Cancel"
    override val save = "Save"
    override val close = "Close"
    override val dismiss = "Dismiss"
    override val confirm = "Confirm"
    override val refresh = "Refresh"
    override val delete = "Delete"
    override val create = "Create"
    override val details = "Details"
    override val open = "Open"
    override val openProjectExplorer = "Open project explorer"
    override val saveFile = "Save file"
    override val webPreview = "Web Preview"
    override val sourceControl = "Source Control"
    override val toggleBottomPanel = "Toggle bottom panel"
    override val moreOptions = "More options"
    override val switchWorkspace = "Choose Workspace"
    override val repositoryManager = "Repository Manager"
    override val gitAccountsCredentials = "Git Accounts & Credentials"
    override val backupRestore = "Backup & Restore"
    override val languageServicesLsp = "Language Services (LSP)"
    override val optionalLinuxRuntime = "Optional Linux Runtime"
    override val settings = "Settings"
    override val workspaceSafLabel = "External (Outside Android/data · SAF)"
    override val workspaceAndroidDataLabel = "External (Android/data)"
    override val workspaceInternalLabel = "Internal Workspace"
    override val branchPrefix = "branch"
    override val workspacePickerTitle = "Choose Workspace Location"
    override val workspacePickerSubtitle = "Select internal app storage or external storage for your project files."
    override val workspaceTypeInternalTitle = "Internal Storage"
    override val workspaceTypeInternalDesc = "Private app directory. Fastest I/O with full Git and terminal support."
    override val workspaceTypeExternalTitle = "External Storage"
    override val workspaceTypeExternalDesc = "Store projects inside JCode's Android/data folder or pick any folder outside Android/data."
    override val externalChooseModeTitle = "Choose External Location"
    override val externalAndroidDataTitle = "Inside Android/data (JCode Folder)"
    override val externalAndroidDataDesc = "Direct access to JCode's Android/data/files directory. No extra permissions needed, visible in file managers, full Git support."
    override val externalManualOutsideTitle = "Manual Outside Android/data"
    override val externalManualOutsideDesc = "Open Android's system folder picker (SAF) to select Documents, Downloads, or custom folders outside Android/data."
    override val activePathLabel = "Location"
    override val openOrSeedAndroidDataBtn = "Use Android/data Workspace"
    override val chooseManualSafFolderBtn = "Browse Folder Outside Android/data"
    override val useInternalStorageBtn = "Use Internal Workspace"
    override val existingProjectsInLocation = "Projects in this location"
    override val newProjectInLocation = "New Project Here"
    override val noProjectsInLocation = "No projects yet in this location. Tap below to create starter-web-app."
    override val externalUnavailableError = "External Android/data storage is currently unavailable on this device."
    override val searchFilesHint = "Search files..."
    override val newFile = "New File"
    override val newFolder = "New Folder"
    override val newProject = "New"
    override val safFolder = "SAF Folder"
    override val importSafToInternal = "Import SAF Folder to Internal Git Workspace"
    override val emptyWorkspaceTitle = "No File Open"
    override val emptyWorkspaceBody = "Open a file from the Project Explorer, inspect Git changes, or clone a repository."
    override val explorerLabel = "Explorer"
    override val gitLabel = "Git"
    override val cloneLabel = "Clone"
    override val unsavedChangesTitle = "Unsaved changes"
    override val unsavedChangesPrompt = "Do you want to save before closing this tab?"
    override val saveAndClose = "Save & Close"
    override val discard = "Discard"
    override val findHint = "Find..."
    override val replaceHint = "Replace with..."
    override val replace = "Replace"
    override val replaceAll = "All"
    override val terminalTab = "Terminal"
    override val consoleTab = "Console"
    override val problemsTab = "Problems"
    override val hidePanel = "Hide Panel"
    override val terminalPlaceholder = "Enter command (e.g. git status, ls, help)..."
    override val runCommand = "Run command"
    override val openLspManager = "Open Language Services Manager"
    override val noLspProblemsMessage = "No optional Language Server installed or enabled. Basic local syntax & snippets are active in CodeMirror."
    override val activeLspProblemsMessage = "Language Server(s) active. Zero diagnostics reported."
    override val appearanceSection = "Appearance & Language"
    override val appLanguageLabel = "App Language"
    override val appLanguageSubtitle = "Switch interface language between Indonesian and English immediately"
    override val themeLabel = "Theme"
    override val themeDark = "Dark"
    override val themeLight = "Light"
    override val themeSystem = "System"
    override val dynamicColorsTitle = "Material You Dynamic Colors"
    override val dynamicColorsSubtitle = "Use Android 12+ wallpaper palette accents"
    override val workspaceStorageSection = "Workspace Storage"
    override val currentWorkspaceLocation = "Current workspace"
    override val chooseWorkspaceBtn = "Choose Workspace (Internal / External)"
    override val codeEditorSection = "Code Editor (CodeMirror 6)"
    override val editorFontSize = "Editor Font Size"
    override val editorFontFamily = "Editor Font Family"
    override val tabSizeLabel = "Tab Size"
    override val spacesSuffix = "spaces"
    override val wordWrapTitle = "Word Wrap"
    override val wordWrapSubtitle = "Wrap long lines within viewport width"
    override val lineNumbersTitle = "Line Numbers"
    override val lineNumbersSubtitle = "Display gutter line numbers and folding"
    override val minimapTitle = "Minimap"
    override val minimapSubtitle = "Disable on low-memory Android 12 devices"
    override val autoSaveTitle = "Auto-Save"
    override val autoSaveSubtitle = "Automatically write edits after a short pause"
    override val autoCloseBracketsTitle = "Auto-Close Brackets"
    override val autoCloseBracketsSubtitle = "Automatically insert closing (), {}, [], and quotes"
    override val autocompleteTitle = "Local Autocomplete & Snippets"
    override val autocompleteSubtitle = "Provide offline keyword and snippet suggestions"
    override val terminalPreviewSection = "Terminal & Web Preview"
    override val terminalFontSize = "Terminal Font Size"
    override val previewJsTitle = "Enable JavaScript in Web Preview"
    override val previewJsSubtitle = "Allow JS execution inside isolated project preview"
    override val previewReloadTitle = "Refresh Preview After Saving"
    override val previewReloadSubtitle = "Automatically reload HTML preview when saving files"
    override val gitIdentitySection = "Git Identity & Workspace"
    override val gitIdentityHint = "Configured independently from GitHub/GitLab/Bitbucket credentials."
    override val defaultSubdirLabel = "Default workspace folder name"
    override val githubClientIdLabel = "GitHub OAuth Device Flow Client ID (optional)"
    override val accountsModulesSection = "Accounts, Modules & Backup"
    override val accountsRowSubtitle = "Manage GitHub, GitLab, Bitbucket & HTTPS tokens"
    override val lspRowSubtitle = "Install, update, and enable language servers independently"
    override val linuxRowSubtitle = "Configure 5-level terminal tiers (Basic to Full Linux)"
    override val backupRowSubtitle = "Export or restore projects as ZIP (excludes tokens)"
    override val appInfoSection = "Application Information"
    override val appInfoSubtitle = "Native Kotlin + Jetpack Compose · Android 12+ (API 31+) · Offline CodeMirror 6 · Eclipse JGit"
    override val lspTitle = "LSP Marketplace"
    override val lspOverviewBanner = "Language servers are optional external modules. To keep the base APK lightweight and compliant with Android security rules, JCode never fakes IntelliSense or auto-downloads untrusted binaries."
    override val lspLocalFeaturesNote = "Built-in offline features already active without LSP: 16-language syntax highlighting, bracket matching, code folding, and local keyword snippets."
    override val lspRescanBtn = "Re-check Storage"
    override val lspRescanDone = "LSP storage re-scanned."
    override val lspStatusReady = "Installed & ready"
    override val lspStatusBlocked = "Cannot activate yet"
    override val lspWhyBlockedTitle = "Why it cannot be enabled"
    override val lspWhyCannotEnableBtn = "Why Inactive?"
    override val lspConfigureBtn = "Configure Server"
    override val lspLaunchCommandLabel = "LSP launch command"
    override val lspStoragePathLabel = "Expected module directory"
    override val lspDialogTitlePrefix = "Why cannot activate"
    override val lspDialogWhyLabel = "Blocker / Root Cause"
    override val lspDialogHowLabel = "Requirements to Activate"
    override val lspDialogOfflineWorkingLabel = "Already Active Without LSP"
    override val lspDialogOfflineWorkingBody = "CodeMirror 6 syntax highlighting, auto-close brackets, search/replace, and local snippets remain active offline."
    override val lspBlockedBannerMessage = "Cannot enable this LSP switch until its package is installed."
    override val cloneTitle = "Clone Repository"
    override val cloneWorkspaceChoiceLabel = "Target Workspace & Folder"
    override val cloneInternalOption = "Internal"
    override val cloneExternalAppDataOption = "Android/data"
    override val cloneExternalSafOption = "External Folder"
    override val cloneInternalDesc = "Fast private app storage with full JGit & terminal support."
    override val cloneExternalAppDataDesc = "External JCode Android/data folder with full JGit support."
    override val cloneExternalSafDesc = "Pick any external folder (Documents, Downloads, SD card) and sync cloned files there."
    override val cloneParentSubfolderLabel = "Parent workspace subfolder (optional)"
    override val clonePickSafFolderBtn = "Choose External Folder"
    override val cloneChangeSafFolderBtn = "Change Folder"
    override val cloneNoSafFolderSelected = "No external folder selected yet"
    override val cloneSelectedSafFolderPrefix = "Selected folder"
    override val cloneCreateSubfolderInSaf = "Create repository subfolder inside chosen folder"
    override val cloneOpenAfterModeLabel = "Open workspace after clone"
    override val cloneOpenSafDirectly = "Open External SAF folder"
    override val cloneOpenInternalGitCopy = "Open Git-backed local workspace"
    override val cloneDestinationPreviewLabel = "Clone destination"
    override val lspMarketplaceSubtitle = "Install only the language servers you need. Standalone on-device analyzers run immediately, with optional custom package URLs."
    override val lspSearchPlaceholder = "Search language or server..."
    override val lspFilterAll = "All"
    override val lspFilterInstalled = "Installed"
    override val lspFilterActive = "Active"
    override val lspLanguageNameLabel = "Language"
    override val lspServerNameLabel = "Language Server"
    override val lspDownloadSizeLabel = "Download Size"
    override val lspInstalledSizeLabel = "Installed Size"
    override val lspRequiredRuntimeLabel = "Required Runtime"
    override val lspAndroidCompatLabel = "Android Compatibility"
    override val lspCompatFull = "Compatible (Standalone On-Device)"
    override val lspCompatBridged = "Compatible (Runtime + Analyzer)"
    override val lspCompatExperimental = "Compatible (Modular / Custom URL)"
    override val lspInstallBtn = "Install"
    override val lspUpdateBtn = "Update"
    override val lspUninstallBtn = "Uninstall"
    override val lspEnableBtn = "Enable"
    override val lspDisableBtn = "Disable"
    override val lspInstallingBtn = "Installing..."
    override val lspInstalledCountBadge = "installed"
    override val lspEnabledCountBadge = "enabled"
    override val lspVersionLabel = "Version"
    override val lspUpdateAvailableLabel = "Update available"
    override val lspCustomPackageUrlLabel = "Custom package / archive URL (optional)"
    override val lspNoPackagesMatch = "No LSP packages match your filter."
    override val lspProblemsLineColFormat = "Ln %d, Col %d"
    override val terminalLevelsTitle = "JCode Bionic Profiles (1–5)"
    override val terminalLevelsSubtitle = "Choose the Android/Bionic capability profile you need. Native tools run from \$PREFIX/bin or APK jniLibs; missing binaries return exit code 127."
    override val terminalActiveLevelBadge = "ACTIVE"
    override val terminalInstalledLevelBadge = "INSTALLED"
    override val terminalNotInstalledBadge = "NOT INSTALLED"
    override val terminalIncludedToolsLabel = "Profile capabilities"
    override val terminalStorageFootprintLabel = "Estimated footprint"
    override val terminalArchiveUrlOptionalLabel = "Custom bootstrap / archive URL (optional)"
    override val terminalInstallLevelBtn = "Install Level"
    override val terminalActivateLevelBtn = "Activate"
    override val terminalUninstallLevelBtn = "Uninstall"
    override val terminalBuiltInBadge = "Built-in"
    override val terminalOpenLevelManagerBtn = "Terminal Levels"
    override val terminalLevelSwitchShort = "L%d"
    override val terminalRuntimeStorageLabel = "Runtime storage used"
    override val terminalUpdateLevelBtn = "Update"
    override val terminalRepairLevelBtn = "Repair"
    override val terminalLevelsTabLabel = "Bionic Profiles (1–5)"
    override val terminalPkgTabLabel = "Package Manager (pkg)"
    override val pkgRepoSubtitle = "Android/Bionic APT & dpkg package manager for com.jcode.editor (\$PREFIX). Installs real .deb archives with SHA-256 verification."
    override val pkgUpdateRepoBtn = "pkg update"
    override val pkgUpgradeAllBtn = "pkg upgrade"
    override val pkgSearchPlaceholder = "Search pkg packages..."
    override val pkgRepairBtn = "Repair"
    override val pkgIsolatedNotice = "Strictly native Android/Bionic (no PRoot/Debian). Use 'pkg update [url]' or 'dpkg -i <file.deb>'."
    override val pkgBrokenBadge = "BROKEN"
    override val lspRuntimeStatusLabel = "Runtime Status"
    override val lspRestartBtn = "Restart"
    override val lspRepairBtn = "Repair"
    override val lspLogsBtn = "Logs"
    override val lspProcessesBtn = "Processes"
    override val lspLogsTitle = "LSP Manager Logs"
    override val lspNoLogsMsg = "No LSP logs recorded yet."
    override val projectManageTitle = "Manage Project"
    override val projectRenameBtn = "Rename"
    override val projectRelocateBtn = "Move / Relocate"
    override val projectOpenFolderBtn = "Location"
    override val projectRemoveFromListBtn = "Remove from List"
    override val projectDeletePermanentlyBtn = "Delete Permanently"
    override val projectDeleteConfirmTitle = "Permanently Delete Project?"
    override val projectDeleteConfirmBody = "This will permanently delete project '%1\$s' and ALL files inside:\n%2\$s\n\nOther folders will NOT be affected."
    override val projectRelocateTitle = "Move Project Location"
    override val projectPathCopiedMsg = "Project path copied"
    override val safGitBridgeLabel = "External SAF Workspace Bridge (Incremental Git Sync)"
    override val systemFilterLabel = "System"
    override val systemInternalTab = "Internal"
    override val systemExternalTab = "External"
    override val systemCustomTab = "Custom"
    override val addCustomFolderBtn = "Open Custom Folder"
    override val noProjectsInSystemMode = "No projects in this storage mode yet."
    override val openTermuxTerminal = "Open Termux Terminal"
    override val termuxTitle = "JCode Termux"
    override val fullscreenMode = "Fullscreen"
    override val halfScreenMode = "Half-Screen"
    override val termuxPlaceholder = "Enter command (e.g. pkg install python, ls ~, cd \$PREFIX)..."
    override val copyAllBtn = "Copy All"
    override val copySelectedBtn = "Copy Selected"
    override val selectAllBtn = "Select All"
    override val clearSelectionBtn = "Clear"
    override val selectedCountFormat = "%d selected"
    override val copiedAllMsg = "Copied terminal session to clipboard"
    override val copiedSelectedFormat = "Copied %d selected line(s)"
    override val dragToResizeCd = "Drag to resize bottom panel"
    override val setupSharedStorageCd = "Link Android shared storage"
    override val minimizePanel = "Minimize"
    override val terminalOnLabel = "TERMINAL ON"
    override val storageAccessSection = "Shared Storage & Permissions"
    override val allFilesAccessTitle = "All Files Access (/sdcard)"
    override val allFilesAccessGrantedDesc = "Granted. Direct POSIX access to /sdcard, ~/storage/* symlinks, and custom external clone paths is active."
    override val allFilesAccessMissingDesc = "Not granted. Enable All Files Access for direct /sdcard terminal and custom clone access, or use SAF folders."
    override val grantAllFilesAccessBtn = "Grant All Files Access"
    override val linkedSafRootsLabel = "Linked SAF fallback roots"
    override val linkSafFolderBtn = "Link SAF Folder"
}

object IndonesianStrings : AppStrings {
    override val languageName = "Bahasa Indonesia"
    override val back = "Kembali"
    override val cancel = "Batal"
    override val save = "Simpan"
    override val close = "Tutup"
    override val dismiss = "Tutup"
    override val confirm = "Konfirmasi"
    override val refresh = "Segarkan"
    override val delete = "Hapus"
    override val create = "Buat"
    override val details = "Detail"
    override val open = "Buka"
    override val openProjectExplorer = "Buka penjelajah proyek"
    override val saveFile = "Simpan file"
    override val webPreview = "Pratinjau Web"
    override val sourceControl = "Kontrol Sumber (Git)"
    override val toggleBottomPanel = "Buka/tutup panel bawah"
    override val moreOptions = "Opsi lainnya"
    override val switchWorkspace = "Pilih Workspace"
    override val repositoryManager = "Manajer Repositori"
    override val gitAccountsCredentials = "Akun & Kredensial Git"
    override val backupRestore = "Cadangkan & Pulihkan"
    override val languageServicesLsp = "Layanan Bahasa (LSP)"
    override val optionalLinuxRuntime = "Runtime Linux Opsional"
    override val settings = "Pengaturan"
    override val workspaceSafLabel = "Eksternal (Di Luar Android/data · SAF)"
    override val workspaceAndroidDataLabel = "Eksternal (Android/data JCode)"
    override val workspaceInternalLabel = "Workspace Internal"
    override val branchPrefix = "cabang"
    override val workspacePickerTitle = "Pilih Lokasi Workspace"
    override val workspacePickerSubtitle = "Pilih penyimpanan internal aplikasi atau eksternal untuk proyek Anda."
    override val workspaceTypeInternalTitle = "Penyimpanan Internal"
    override val workspaceTypeInternalDesc = "Folder privat aplikasi. Akses tercepat dengan dukungan penuh Git dan terminal."
    override val workspaceTypeExternalTitle = "Penyimpanan Eksternal"
    override val workspaceTypeExternalDesc = "Simpan proyek di dalam Android/data milik JCode atau pilih manual folder di luar Android/data."
    override val externalChooseModeTitle = "Pilih Lokasi Eksternal"
    override val externalAndroidDataTitle = "Di dalam Android/data (Folder JCode)"
    override val externalAndroidDataDesc = "Akses langsung ke folder Android/data/files milik JCode. Tanpa izin tambahan, terlihat di file manager, dan mendukung Git penuh."
    override val externalManualOutsideTitle = "Pilih Manual di Luar Android/data"
    override val externalManualOutsideDesc = "Buka pemilih folder sistem Android (SAF) untuk memilih folder Documents, Downloads, atau folder lain di luar Android/data."
    override val activePathLabel = "Lokasi"
    override val openOrSeedAndroidDataBtn = "Gunakan Workspace Android/data"
    override val chooseManualSafFolderBtn = "Pilih Folder di Luar Android/data"
    override val useInternalStorageBtn = "Gunakan Workspace Internal"
    override val existingProjectsInLocation = "Proyek di lokasi ini"
    override val newProjectInLocation = "Proyek Baru di Sini"
    override val noProjectsInLocation = "Belum ada proyek di lokasi ini. Ketuk tombol di bawah untuk membuat starter-web-app."
    override val externalUnavailableError = "Penyimpanan eksternal Android/data sedang tidak tersedia di perangkat ini."
    override val searchFilesHint = "Cari file..."
    override val newFile = "File Baru"
    override val newFolder = "Folder Baru"
    override val newProject = "Baru"
    override val safFolder = "Folder SAF"
    override val importSafToInternal = "Impor Folder SAF ke Workspace Git Internal"
    override val emptyWorkspaceTitle = "Belum Ada File Terbuka"
    override val emptyWorkspaceBody = "Buka file dari Penjelajah Proyek, cek perubahan Git, atau clone repositori."
    override val explorerLabel = "Penjelajah"
    override val gitLabel = "Git"
    override val cloneLabel = "Clone"
    override val unsavedChangesTitle = "Perubahan belum disimpan"
    override val unsavedChangesPrompt = "Simpan perubahan sebelum menutup tab ini?"
    override val saveAndClose = "Simpan & Tutup"
    override val discard = "Buang"
    override val findHint = "Cari teks..."
    override val replaceHint = "Ganti dengan..."
    override val replace = "Ganti"
    override val replaceAll = "Semua"
    override val terminalTab = "Terminal"
    override val consoleTab = "Konsol"
    override val problemsTab = "Masalah"
    override val hidePanel = "Sembunyikan"
    override val terminalPlaceholder = "Masukkan perintah (mis. git status, ls, help)..."
    override val runCommand = "Jalankan perintah"
    override val openLspManager = "Buka Pengelola Layanan Bahasa (LSP)"
    override val noLspProblemsMessage = "Belum ada Language Server opsional yang terpasang atau aktif. Sorotan sintaks dan cuplikan lokal CodeMirror tetap berjalan."
    override val activeLspProblemsMessage = "Language Server aktif. Tidak ada error diagnostik."
    override val appearanceSection = "Tampilan & Bahasa"
    override val appLanguageLabel = "Bahasa Aplikasi"
    override val appLanguageSubtitle = "Ubah bahasa antarmuka antara Bahasa Indonesia dan English secara langsung"
    override val themeLabel = "Tema"
    override val themeDark = "Gelap"
    override val themeLight = "Terang"
    override val themeSystem = "Sistem"
    override val dynamicColorsTitle = "Warna Dinamis Material You"
    override val dynamicColorsSubtitle = "Gunakan aksen palet wallpaper Android 12+"
    override val workspaceStorageSection = "Penyimpanan Workspace"
    override val currentWorkspaceLocation = "Workspace aktif"
    override val chooseWorkspaceBtn = "Pilih Workspace (Internal / Eksternal)"
    override val codeEditorSection = "Editor Kode (CodeMirror 6)"
    override val editorFontSize = "Ukuran Font Editor"
    override val editorFontFamily = "Jenis Font Editor"
    override val tabSizeLabel = "Ukuran Tab"
    override val spacesSuffix = "spasi"
    override val wordWrapTitle = "Pembungkusan Baris (Word Wrap)"
    override val wordWrapSubtitle = "Bungkus baris panjang agar muat di layar"
    override val lineNumbersTitle = "Nomor Baris"
    override val lineNumbersSubtitle = "Tampilkan nomor baris dan pelipatan kode"
    override val minimapTitle = "Minimap"
    override val minimapSubtitle = "Nonaktifkan di perangkat Android 12 ber-RAM rendah"
    override val autoSaveTitle = "Simpan Otomatis"
    override val autoSaveSubtitle = "Simpan perubahan otomatis setelah jeda singkat"
    override val autoCloseBracketsTitle = "Tutup Kurung Otomatis"
    override val autoCloseBracketsSubtitle = "Sisipkan (), {}, [], dan tanda kutip penutup otomatis"
    override val autocompleteTitle = "Pelengkapan Otomatis & Snippet Lokal"
    override val autocompleteSubtitle = "Sediakan saran kata kunci dan cuplikan kode secara offline"
    override val terminalPreviewSection = "Terminal & Pratinjau Web"
    override val terminalFontSize = "Ukuran Font Terminal"
    override val previewJsTitle = "Aktifkan JavaScript di Pratinjau Web"
    override val previewJsSubtitle = "Izinkan eksekusi JS di dalam pratinjau proyek terisolasi"
    override val previewReloadTitle = "Muat Ulang Pratinjau Saat Menyimpan"
    override val previewReloadSubtitle = "Perbarui pratinjau HTML otomatis saat file disimpan"
    override val gitIdentitySection = "Identitas Git & Direktori"
    override val gitIdentityHint = "Diatur terpisah dari kredensial akun GitHub/GitLab/Bitbucket."
    override val defaultSubdirLabel = "Nama folder workspace bawaan"
    override val githubClientIdLabel = "Client ID GitHub OAuth Device Flow (opsional)"
    override val accountsModulesSection = "Akun, Modul & Cadangan"
    override val accountsRowSubtitle = "Kelola token GitHub, GitLab, Bitbucket & HTTPS"
    override val lspRowSubtitle = "Pasang, perbarui, dan aktifkan language server secara mandiri"
    override val linuxRowSubtitle = "Atur 5 level terminal (Basic hingga Full Linux)"
    override val backupRowSubtitle = "Ekspor atau pulihkan proyek sebagai ZIP (tanpa token)"
    override val appInfoSection = "Informasi Aplikasi"
    override val appInfoSubtitle = "Native Kotlin + Jetpack Compose · Android 12+ (API 31+) · CodeMirror 6 Offline · Eclipse JGit"
    override val lspTitle = "LSP Marketplace"
    override val lspOverviewBanner = "Language server adalah modul eksternal opsional. Agar ukuran APK tetap ringan dan sesuai aturan keamanan Android, JCode tidak memalsukan IntelliSense atau mengunduh biner eksekusi otomatis."
    override val lspLocalFeaturesNote = "Fitur offline bawaan sudah aktif tanpa LSP: pewarnaan sintaks 16 bahasa, tutup kurung otomatis, pelipatan kode, dan snippet lokal."
    override val lspRescanBtn = "Cek Ulang Penyimpanan"
    override val lspRescanDone = "Penyimpanan modul LSP telah dipindai ulang."
    override val lspStatusReady = "Terpasang & siap"
    override val lspStatusBlocked = "Belum bisa diaktifkan"
    override val lspWhyBlockedTitle = "Alasan tidak bisa aktif"
    override val lspWhyCannotEnableBtn = "Kenapa Tidak Aktif?"
    override val lspConfigureBtn = "Atur Perintah"
    override val lspLaunchCommandLabel = "Perintah menjalankan LSP"
    override val lspStoragePathLabel = "Direktori modul yang diharapkan"
    override val lspDialogTitlePrefix = "Mengapa tidak bisa aktif"
    override val lspDialogWhyLabel = "Penyebab Utama"
    override val lspDialogHowLabel = "Syarat untuk Mengaktifkan"
    override val lspDialogOfflineWorkingLabel = "Yang Sudah Berjalan Tanpa LSP"
    override val lspDialogOfflineWorkingBody = "Pewarnaan sintaks CodeMirror 6, tutup kurung otomatis, cari/ganti, dan snippet lokal tetap aktif secara offline."
    override val lspBlockedBannerMessage = "Sakelar LSP ini belum bisa diaktifkan karena paketnya belum terpasang."
    override val cloneTitle = "Clone Repositori"
    override val cloneWorkspaceChoiceLabel = "Pilih Workspace & Folder Tujuan"
    override val cloneInternalOption = "Internal"
    override val cloneExternalAppDataOption = "Android/data"
    override val cloneExternalSafOption = "Folder Eksternal"
    override val cloneInternalDesc = "Penyimpanan privat aplikasi tercepat dengan dukungan penuh JGit & terminal."
    override val cloneExternalAppDataDesc = "Folder eksternal Android/data milik JCode dengan dukungan penuh JGit."
    override val cloneExternalSafDesc = "Pilih sendiri folder eksternal (Documents, Downloads, SD card) lalu sinkronkan hasil clone ke sana."
    override val cloneParentSubfolderLabel = "Subfolder induk workspace (opsional)"
    override val clonePickSafFolderBtn = "Pilih Folder Sendiri"
    override val cloneChangeSafFolderBtn = "Ganti Folder"
    override val cloneNoSafFolderSelected = "Belum ada folder eksternal yang dipilih"
    override val cloneSelectedSafFolderPrefix = "Folder dipilih"
    override val cloneCreateSubfolderInSaf = "Buat subfolder repositori di dalam folder terpilih"
    override val cloneOpenAfterModeLabel = "Buka workspace setelah clone"
    override val cloneOpenSafDirectly = "Buka Folder Eksternal (SAF)"
    override val cloneOpenInternalGitCopy = "Buka Workspace Lokal Berbasis Git"
    override val cloneDestinationPreviewLabel = "Tujuan clone"
    override val lspMarketplaceSubtitle = "Pasang hanya Language Server bahasa yang Anda butuhkan. Berjalan mandiri tanpa harus instal lewat terminal, serta mendukung URL paket kustom."
    override val lspSearchPlaceholder = "Cari bahasa atau nama server..."
    override val lspFilterAll = "Semua"
    override val lspFilterInstalled = "Terpasang"
    override val lspFilterActive = "Aktif"
    override val lspLanguageNameLabel = "Nama Bahasa"
    override val lspServerNameLabel = "Language Server"
    override val lspDownloadSizeLabel = "Ukuran Unduhan"
    override val lspInstalledSizeLabel = "Ukuran Setelah Instalasi"
    override val lspRequiredRuntimeLabel = "Runtime Diperlukan"
    override val lspAndroidCompatLabel = "Kompatibilitas Android"
    override val lspCompatFull = "Kompatibel (Mandiri di Perangkat)"
    override val lspCompatBridged = "Kompatibel (Runtime + Analyzer)"
    override val lspCompatExperimental = "Kompatibel (Modular / URL Kustom)"
    override val lspInstallBtn = "Install"
    override val lspUpdateBtn = "Update"
    override val lspUninstallBtn = "Uninstall"
    override val lspEnableBtn = "Enable"
    override val lspDisableBtn = "Disable"
    override val lspInstallingBtn = "Memasang..."
    override val lspInstalledCountBadge = "terpasang"
    override val lspEnabledCountBadge = "aktif"
    override val lspVersionLabel = "Versi"
    override val lspUpdateAvailableLabel = "Pembaruan tersedia"
    override val lspCustomPackageUrlLabel = "URL paket / arsip kustom (opsional)"
    override val lspNoPackagesMatch = "Tidak ada paket LSP yang cocok dengan filter."
    override val lspProblemsLineColFormat = "Brs %d, Kol %d"
    override val terminalLevelsTitle = "5 Profil Terminal JCode"
    override val terminalLevelsSubtitle = "Pilih profil Android/Bionic sesuai kebutuhan. Biner native berjalan dari \$PREFIX/bin atau jniLibs APK; biner yang belum terpasang mengembalikan kode 127."
    override val terminalActiveLevelBadge = "AKTIF"
    override val terminalInstalledLevelBadge = "TERPASANG"
    override val terminalNotInstalledBadge = "BELUM TERPASANG"
    override val terminalIncludedToolsLabel = "Kemampuan profil"
    override val terminalStorageFootprintLabel = "Perkiraan ukuran"
    override val terminalArchiveUrlOptionalLabel = "URL arsip / bootstrap kustom (opsional)"
    override val terminalInstallLevelBtn = "Pasang Level"
    override val terminalActivateLevelBtn = "Aktifkan"
    override val terminalUninstallLevelBtn = "Hapus"
    override val terminalBuiltInBadge = "Bawaan"
    override val terminalOpenLevelManagerBtn = "Level Terminal"
    override val terminalLevelSwitchShort = "L%d"
    override val terminalRuntimeStorageLabel = "Penyimpanan runtime terpakai"
    override val terminalUpdateLevelBtn = "Perbarui"
    override val terminalRepairLevelBtn = "Perbaiki"
    override val terminalLevelsTabLabel = "Profil Bionic (1–5)"
    override val terminalPkgTabLabel = "Package Manager (pkg)"
    override val pkgRepoSubtitle = "Pengelola paket APT & dpkg Android/Bionic untuk com.jcode.editor (\$PREFIX). Memasang arsip .deb asli dengan verifikasi SHA-256."
    override val pkgUpdateRepoBtn = "pkg update"
    override val pkgUpgradeAllBtn = "pkg upgrade"
    override val pkgSearchPlaceholder = "Cari paket pkg..."
    override val pkgRepairBtn = "Perbaiki"
    override val pkgIsolatedNotice = "Murni native Android/Bionic (tanpa PRoot/Debian). Gunakan 'pkg update [url]' atau 'dpkg -i <file.deb>'."
    override val pkgBrokenBadge = "RUSAK"
    override val lspRuntimeStatusLabel = "Status Runtime"
    override val lspRestartBtn = "Restart"
    override val lspRepairBtn = "Perbaiki"
    override val lspLogsBtn = "Log"
    override val lspProcessesBtn = "Proses"
    override val lspLogsTitle = "Log LSP Manager"
    override val lspNoLogsMsg = "Belum ada catatan log LSP."
    override val projectManageTitle = "Kelola Proyek"
    override val projectRenameBtn = "Ubah Nama"
    override val projectRelocateBtn = "Pindah Lokasi"
    override val projectOpenFolderBtn = "Lokasi"
    override val projectRemoveFromListBtn = "Hapus dari Daftar"
    override val projectDeletePermanentlyBtn = "Hapus Permanen"
    override val projectDeleteConfirmTitle = "Hapus Proyek Secara Permanen?"
    override val projectDeleteConfirmBody = "Tindakan ini akan menghapus permanen proyek '%1\$s' beserta SELURUH file di dalamnya:\n%2\$s\n\nFolder lain TIDAK akan terdampak."
    override val projectRelocateTitle = "Pindahkan Lokasi Proyek"
    override val projectPathCopiedMsg = "Lokasi proyek disalin"
    override val safGitBridgeLabel = "Jembatan Workspace SAF Eksternal (Sinkronisasi Git Inkremental)"
    override val systemFilterLabel = "Sistem"
    override val systemInternalTab = "Internal"
    override val systemExternalTab = "Eksternal"
    override val systemCustomTab = "Kustom"
    override val addCustomFolderBtn = "Buka Folder Kustom"
    override val noProjectsInSystemMode = "Belum ada proyek di mode penyimpanan ini."
    override val openTermuxTerminal = "Buka Terminal Termux"
    override val termuxTitle = "JCode Termux"
    override val fullscreenMode = "Layar Penuh"
    override val halfScreenMode = "Setengah Layar"
    override val termuxPlaceholder = "Masukkan perintah (mis. pkg install python, ls ~, cd \$PREFIX)..."
    override val copyAllBtn = "Salin Semua"
    override val copySelectedBtn = "Salin Terpilih"
    override val selectAllBtn = "Pilih Semua"
    override val clearSelectionBtn = "Bersihkan"
    override val selectedCountFormat = "%d dipilih"
    override val copiedAllMsg = "Seluruh sesi terminal disalin ke papan klip"
    override val copiedSelectedFormat = "%d baris terpilih disalin"
    override val dragToResizeCd = "Seret untuk mengubah ukuran panel bawah"
    override val setupSharedStorageCd = "Tautkan penyimpanan bersama Android"
    override val minimizePanel = "Perkecil"
    override val terminalOnLabel = "TERMINAL ON"
    override val storageAccessSection = "Penyimpanan Bersama & Izin"
    override val allFilesAccessTitle = "Akses Semua File (/sdcard)"
    override val allFilesAccessGrantedDesc = "Diizinkan. Akses POSIX langsung ke /sdcard, symlink ~/storage/*, dan path clone kustom aktif."
    override val allFilesAccessMissingDesc = "Belum diizinkan. Aktifkan Akses Semua File untuk akses /sdcard langsung di terminal & clone kustom, atau gunakan folder SAF."
    override val grantAllFilesAccessBtn = "Izinkan Akses Semua File"
    override val linkedSafRootsLabel = "Folder SAF fallback tertaut"
    override val linkSafFolderBtn = "Tautkan Folder SAF"
}

fun stringsFor(language: AppLanguage): AppStrings = when (language) {
    AppLanguage.INDONESIAN -> IndonesianStrings
    AppLanguage.ENGLISH -> EnglishStrings
}

val LocalAppStrings = staticCompositionLocalOf<AppStrings> { EnglishStrings }
