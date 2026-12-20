package org.schabi.newpipe.settings;

import static org.schabi.newpipe.extractor.utils.Utils.isBlank;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;
import androidx.preference.SwitchPreferenceCompat;

import com.grack.nanojson.JsonParserException;
import com.nononsenseapps.filepicker.Utils;

import org.schabi.newpipe.NewPipeDatabase;
import org.schabi.newpipe.R;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.local.subscription.SubscriptionManager;
import org.schabi.newpipe.local.subscription.SubscriptionsImportExportHelper;
import org.schabi.newpipe.settings.export.BackupFileLocator;
import org.schabi.newpipe.settings.export.ForeignBackupConverter;
import org.schabi.newpipe.settings.export.ImportExportManager;
import org.schabi.newpipe.streams.io.NoFileManagerSafeGuard;
import org.schabi.newpipe.streams.io.StoredDirectoryHelper;
import org.schabi.newpipe.streams.io.StoredFileHelper;
import org.schabi.newpipe.util.FilePickerActivityHelper;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.ZipHelper;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class BackupRestoreSettingsFragment extends BasePreferenceFragment {

    private static final String ZIP_MIME_TYPE = "application/zip";
    private static final String JSON_MIME_TYPE = "application/json";

    private final SimpleDateFormat exportDateFormat =
            new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
    private ImportExportManager manager;
    private String importExportDataPathKey;
    private final ActivityResultLauncher<Intent> requestImportPathLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    this::requestImportPathResult);
    private final ActivityResultLauncher<Intent> requestExportPathLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    this::requestExportPathResult);
    private final ActivityResultLauncher<Intent> exportSettingsOnlyLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    this::exportSettingsOnlyResult);
    private final ActivityResultLauncher<Intent> importSettingsOnlyLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    this::importSettingsOnlyResult);
    private final ActivityResultLauncher<Intent> scheduledBackupPathLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    this::scheduledBackupPathResult);
    private SubscriptionsImportExportHelper importExportHelper;
    private SwitchPreferenceCompat scheduledBackupSwitch;
    private Preference scheduledBackupPath;


    @Override
    public void onAttach(@NonNull final Context context) {
        super.onAttach(context);
        importExportHelper = new SubscriptionsImportExportHelper(this);
    }

    @Override
    public void onCreatePreferences(@Nullable final Bundle savedInstanceState,
                                    @Nullable final String rootKey) {
        manager = new ImportExportManager(new BackupFileLocator(requireContext()));

        importExportDataPathKey = getString(R.string.import_export_data_path);

        addPreferencesFromResourceRegistry();

        final Preference importDataPreference = requirePreference(R.string.import_data);
        importDataPreference.setOnPreferenceClickListener((Preference p) -> {
            NoFileManagerSafeGuard.launchSafe(
                    requestImportPathLauncher,
                    StoredFileHelper.getPicker(requireContext(),
                            ZIP_MIME_TYPE, getImportExportDataUri()),
                    TAG,
                    getContext()
            );

            return true;
        });

        final Preference exportDataPreference = requirePreference(R.string.export_data);
        exportDataPreference.setOnPreferenceClickListener((final Preference p) -> {
            NoFileManagerSafeGuard.launchSafe(
                    requestExportPathLauncher,
                    StoredFileHelper.getNewPicker(requireContext(),
                            "TubularData-" + exportDateFormat.format(new Date()) + ".zip",
                            ZIP_MIME_TYPE, getImportExportDataUri()),
                    TAG,
                    getContext()
            );

            return true;
        });

        final Preference resetSettings = requirePreference(R.string.reset_settings);
        // Resets all settings by deleting shared preference and restarting the app
        // A dialogue will pop up to confirm if user intends to reset all settings
        resetSettings.setOnPreferenceClickListener(preference -> {
            // Show Alert Dialogue
            final AlertDialog.Builder builder = new AlertDialog.Builder(getContext());
            builder.setMessage(R.string.reset_all_settings);
            builder.setCancelable(true);
            builder.setPositiveButton(R.string.ok, (dialogInterface, i) -> {
                // Deletes all shared preferences xml files.
                final SharedPreferences sharedPreferences =
                        PreferenceManager.getDefaultSharedPreferences(requireContext());
                sharedPreferences.edit().clear().apply();
                // Restarts the app
                if (getActivity() == null) {
                    return;
                }
                NavigationHelper.restartApp(getActivity());
            });
            builder.setNegativeButton(R.string.cancel, (dialogInterface, i) -> {
            });
            final AlertDialog alertDialog = builder.create();
            alertDialog.show();
            return true;
        });

        final Preference exportSubsPreference =
                requirePreference(R.string.export_subscriptions_key);
        exportSubsPreference.setOnPreferenceClickListener(reference -> {
            importExportHelper.onExportSelected();
            return true;
        });

        final Preference importSubsPreference =
                requirePreference(R.string.import_subscriptions_key);
        importSubsPreference.setOnPreferenceClickListener(preference -> {
            importExportHelper.onImportPreviousSelected();
            return true;
        });

        setupSettingsOnly();
        setupScheduledBackup();
        setupClearActions();
    }

    @Override
    public void onPause() {
        super.onPause();
        // the preferences are saved by now: (re)schedule or cancel the periodic backup
        final Context context = getContext();
        if (context != null) {
            ScheduledBackupWorker.schedule(context);
        }
    }

    // ------------------------------------------------------------------ settings only

    private void setupSettingsOnly() {
        requirePreference(R.string.import_settings_only_key)
                .setOnPreferenceClickListener(preference -> {
                    NoFileManagerSafeGuard.launchSafe(
                            importSettingsOnlyLauncher,
                            StoredFileHelper.getPicker(requireContext(), "*/*",
                                    getImportExportDataUri()),
                            TAG,
                            getContext()
                    );
                    return true;
                });
        requirePreference(R.string.export_settings_only_key)
                .setOnPreferenceClickListener(preference -> {
                    NoFileManagerSafeGuard.launchSafe(
                            exportSettingsOnlyLauncher,
                            StoredFileHelper.getNewPicker(requireContext(),
                                    "TubularSettings-" + exportDateFormat.format(new Date())
                                            + ".json",
                                    JSON_MIME_TYPE, getImportExportDataUri()),
                            TAG,
                            getContext()
                    );
                    return true;
                });
    }

    private void exportSettingsOnlyResult(final ActivityResult result) {
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null
                || result.getData().getData() == null) {
            return;
        }
        final Uri uri = result.getData().getData();
        final StoredFileHelper file =
                new StoredFileHelper(requireContext(), uri, JSON_MIME_TYPE);
        try {
            manager.exportSettingsOnly(defaultPreferences, file);
            saveLastImportExportDataUri(uri); // save export path only on success
            Toast.makeText(requireContext(), R.string.export_complete_toast, Toast.LENGTH_SHORT)
                    .show();
        } catch (final Exception e) {
            showErrorSnackbar(e, "Exporting settings");
        }
    }

    private void importSettingsOnlyResult(final ActivityResult result) {
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null
                || result.getData().getData() == null) {
            return;
        }
        final Uri uri = result.getData().getData();
        final StoredFileHelper file = new StoredFileHelper(requireContext(), uri, "*/*");

        new androidx.appcompat.app.AlertDialog.Builder(requireActivity())
                .setMessage(R.string.override_current_data)
                .setPositiveButton(R.string.ok, (d, id) -> {
                    try {
                        manager.importSettingsOnly(file, defaultPreferences);
                    } catch (final IOException | JsonParserException e) {
                        Log.e(TAG, "Importing settings", e);
                        Toast.makeText(requireContext(), R.string.invalid_settings_file,
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    cleanImport(requireContext(), defaultPreferences);
                    finishImport(uri);
                })
                .setNegativeButton(R.string.cancel, (d, id) -> d.cancel())
                .show();
    }

    // ------------------------------------------------------------------ scheduled backup

    private void setupScheduledBackup() {
        scheduledBackupSwitch = requirePreference(R.string.scheduled_backup_key);
        scheduledBackupPath = requirePreference(R.string.scheduled_backup_path_key);
        updateScheduledBackupPathSummary();

        scheduledBackupPath.setOnPreferenceClickListener(preference -> {
            launchScheduledBackupPathPicker();
            return true;
        });
        // switching on without a folder first asks for the folder; the result switches it on
        scheduledBackupSwitch.setOnPreferenceChangeListener((preference, newValue) -> {
            if (Boolean.TRUE.equals(newValue) && isBlank(defaultPreferences.getString(
                    getString(R.string.scheduled_backup_path_key), null))) {
                launchScheduledBackupPathPicker();
                return false;
            }
            return true;
        });
    }

    private void launchScheduledBackupPathPicker() {
        NoFileManagerSafeGuard.launchSafe(
                scheduledBackupPathLauncher,
                StoredDirectoryHelper.getPicker(requireContext()),
                TAG,
                getContext()
        );
    }

    private void scheduledBackupPathResult(final ActivityResult result) {
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null
                || result.getData().getData() == null) {
            return;
        }
        final Context context = requireContext();
        Uri uri = result.getData().getData();
        try {
            if (FilePickerActivityHelper.isOwnFileUri(context, uri)) {
                final File target = Utils.getFileForUri(uri);
                if (!target.canWrite()) {
                    throw new IOException("No write permissions on " + target);
                }
                uri = Uri.fromFile(target);
            } else {
                context.grantUriPermission(context.getPackageName(), uri,
                        StoredDirectoryHelper.PERMISSION_FLAGS);
                if (!new StoredDirectoryHelper(context, uri, null).canWrite()) {
                    throw new IOException("No write permissions on " + uri);
                }
            }
        } catch (final IOException e) {
            Log.e(TAG, "Cannot use scheduled backup folder " + uri, e);
            Toast.makeText(context, R.string.no_available_dir, Toast.LENGTH_LONG).show();
            return;
        }
        defaultPreferences.edit()
                .putString(getString(R.string.scheduled_backup_path_key), uri.toString())
                .apply();
        scheduledBackupSwitch.setChecked(true);
        updateScheduledBackupPathSummary();
        ScheduledBackupWorker.schedule(context);
    }

    private void updateScheduledBackupPathSummary() {
        final String path = defaultPreferences.getString(
                getString(R.string.scheduled_backup_path_key), null);
        scheduledBackupPath.setSummary(isBlank(path) ? null : Uri.decode(path));
    }

    // ------------------------------------------------------------------ clearing

    private void setupClearActions() {
        requirePreference(R.string.clear_foreign_data_key)
                .setOnPreferenceClickListener(preference -> {
                    new androidx.appcompat.app.AlertDialog.Builder(requireActivity())
                            .setTitle(R.string.clear_foreign_data_title)
                            .setMessage(R.string.clear_foreign_data_confirmation)
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.clear, (d, id) -> clearForeignData())
                            .show();
                    return true;
                });
        requirePreference(R.string.clear_subscriptions_key)
                .setOnPreferenceClickListener(preference -> {
                    new androidx.appcompat.app.AlertDialog.Builder(requireActivity())
                            .setTitle(R.string.clear_subscriptions_title)
                            .setMessage(R.string.clear_subscriptions_confirmation)
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.clear, (d, id) -> clearSubscriptions())
                            .show();
                    return true;
                });
    }

    private void clearForeignData() {
        final Context appContext = requireContext().getApplicationContext();
        Executors.newSingleThreadExecutor().execute(() -> {
            final int removed = manager.clearForeignData(defaultPreferences);
            showToastLater(appContext, removed > 0
                    ? appContext.getString(R.string.foreign_data_cleared, removed)
                    : appContext.getString(R.string.foreign_data_nothing_to_clear));
        });
    }

    private void clearSubscriptions() {
        final Context appContext = requireContext().getApplicationContext();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                new SubscriptionManager(appContext).subscriptionTable().deleteAll();
                showToastLater(appContext, appContext.getString(R.string.subscriptions_cleared));
            } catch (final Exception e) {
                Log.e(TAG, "Clearing subscriptions", e);
                showToastLater(appContext, appContext.getString(R.string.general_error));
            }
        });
    }

    private void showToastLater(final Context context, final String message) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show());
    }

    private void requestExportPathResult(final ActivityResult result) {
        if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
            // will be saved only on success
            final Uri lastExportDataUri = result.getData().getData();

            final StoredFileHelper file = new StoredFileHelper(
                    requireContext(), result.getData().getData(), ZIP_MIME_TYPE);

            exportDatabase(file, lastExportDataUri);
        }
    }

    private void requestImportPathResult(final ActivityResult result) {
        if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
            // will be saved only on success
            final Uri lastImportDataUri = result.getData().getData();

            final StoredFileHelper file = new StoredFileHelper(
                    requireContext(), result.getData().getData(), ZIP_MIME_TYPE);

            // a backup from a newer version of a supported app can still be imported: warn first
            final Integer newerVersion = ZipHelper.isValidZipFile(file)
                    ? manager.newerSupportedBackupVersion(file) : null;
            final String message = newerVersion == null
                    ? getString(R.string.override_current_data)
                    : getString(R.string.import_newer_backup, newerVersion) + "\n\n"
                            + getString(R.string.override_current_data);

            new androidx.appcompat.app.AlertDialog.Builder(requireActivity())
                    .setMessage(message)
                    .setPositiveButton(newerVersion == null
                            ? R.string.ok : R.string.import_anyway, (d, id) ->
                            importDatabase(file, lastImportDataUri))
                    .setNegativeButton(R.string.cancel, (d, id) ->
                            d.cancel())
                    .show();
        }
    }

    private void exportDatabase(final StoredFileHelper file, final Uri exportDataUri) {
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            //checkpoint before export
            final Context appContext = requireContext().getApplicationContext();
            executor.submit(() -> NewPipeDatabase.checkpoint(appContext)).get();

            final SharedPreferences preferences = PreferenceManager
                    .getDefaultSharedPreferences(requireContext());
            manager.exportDatabase(preferences, file);

            saveLastImportExportDataUri(exportDataUri); // save export path only on success
            Toast.makeText(requireContext(), R.string.export_complete_toast, Toast.LENGTH_SHORT)
                    .show();
        } catch (final Exception e) {
            showErrorSnackbar(e, "Exporting database and settings");
        }
    }

    private void importDatabase(final StoredFileHelper file, final Uri importDataUri) {
        // check if file is supported
        if (!ZipHelper.isValidZipFile(file)) {
            Toast.makeText(requireContext(), R.string.no_valid_zip_file, Toast.LENGTH_SHORT)
                    .show();
            return;
        }

        try {
            manager.ensureDbDirectoryExists();

            // replace the current database
            if (!manager.extractDb(file)) {
                Toast.makeText(requireContext(), R.string.could_not_import_all_files,
                                Toast.LENGTH_LONG)
                        .show();
            } else if (manager.getLastConvertedFrom() != null) {
                // the backup came from another app (e.g. PipePipe) and was converted
                Toast.makeText(requireContext(),
                                getString(R.string.import_converted_backup,
                                        manager.getLastConvertedFrom().getDisplayName()),
                                Toast.LENGTH_LONG)
                        .show();
            }

            // if settings file exist, ask if it should be imported.
            final boolean hasJsonPrefs = manager.exportHasJsonPrefs(file);
            if (hasJsonPrefs || manager.exportHasSerializedPrefs(file)) {
                // Current PipePipe backups also contain JSON settings, so this warning only
                // appears for old legacy-format ones; its NewPipe 0.27 wording does not fit them.
                final boolean fromPipePipe = manager.getLastConvertedFrom()
                        == ForeignBackupConverter.BackupSource.PIPEPIPE;
                final String legacyWarning = requireContext().getString(fromPipePipe
                        ? R.string.import_settings_vulnerable_format_pipepipe
                        : R.string.import_settings_vulnerable_format);
                new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle(R.string.import_settings)
                        .setMessage(hasJsonPrefs ? null : legacyWarning)
                        .setOnDismissListener(dialog -> finishImport(importDataUri))
                        .setNegativeButton(R.string.cancel, (dialog, which) -> {
                            dialog.dismiss();
                            finishImport(importDataUri);
                        })
                        .setPositiveButton(R.string.ok, (dialog, which) -> {
                            dialog.dismiss();
                            final Context context = requireContext();
                            final SharedPreferences prefs = PreferenceManager
                                    .getDefaultSharedPreferences(context);
                            try {
                                if (hasJsonPrefs) {
                                    manager.loadJsonPrefs(file, prefs);
                                } else {
                                    manager.loadSerializedPrefs(file, prefs);
                                }
                            } catch (IOException | ClassNotFoundException | JsonParserException e) {
                                createErrorNotification(e, "Importing preferences");
                                return;
                            }
                            cleanImport(context, prefs);
                            finishImport(importDataUri);
                        })
                        .show();
            } else {
                finishImport(importDataUri);
            }
        } catch (final Exception e) {
            showErrorSnackbar(e, "Importing database and settings");
        }
    }

    /**
     * Remove settings that are not supposed to be imported on different devices
     * and reset them to default values.
     * @param context the context used for the import
     * @param prefs the preferences used while running the import
     */
    private void cleanImport(@NonNull final Context context,
                             @NonNull final SharedPreferences prefs) {
        // detect which app the settings came from, map them, and remember (and keep) the
        // settings that only exist in that app
        final ForeignBackupConverter.PrefsReport report =
                ForeignBackupConverter.mapForeignPreferences(prefs);
        if (report.getForeignKeys() > 0) {
            Toast.makeText(context,
                            context.getString(R.string.import_foreign_settings_kept,
                                    report.getSource().getDisplayName(),
                                    report.getForeignKeys()),
                            Toast.LENGTH_LONG)
                    .show();
        }
        // the backup folder of another device means nothing here (and has no granted access)
        prefs.edit()
                .remove(context.getString(R.string.scheduled_backup_path_key))
                .putBoolean(context.getString(R.string.scheduled_backup_key), false)
                .apply();

        // Check if media tunnelling needs to be disabled automatically,
        // if it was disabled automatically in the imported preferences.
        final String tunnelingKey = context.getString(R.string.disable_media_tunneling_key);
        final String automaticTunnelingKey =
                context.getString(R.string.disabled_media_tunneling_automatically_key);
        // R.string.disable_media_tunneling_key should always be true
        // if R.string.disabled_media_tunneling_automatically_key equals 1,
        // but we double check here just to be sure and to avoid regressions
        // caused by possible later modification of the media tunneling functionality.
        // R.string.disabled_media_tunneling_automatically_key == 0:
        //     automatic value overridden by user in settings
        // R.string.disabled_media_tunneling_automatically_key == -1: not set
        final boolean wasMediaTunnelingDisabledAutomatically =
                prefs.getInt(automaticTunnelingKey, -1) == 1
                        && prefs.getBoolean(tunnelingKey, false);
        if (wasMediaTunnelingDisabledAutomatically) {
            prefs.edit()
                    .putInt(automaticTunnelingKey, -1)
                    .putBoolean(tunnelingKey, false)
                    .apply();
            NewPipeSettings.setMediaTunneling(context);
        }
    }

    /**
     * Save import path and restart app.
     *
     * @param importDataUri The import path to save
     */
    private void finishImport(final Uri importDataUri) {
        // save import path only on success
        saveLastImportExportDataUri(importDataUri);
        // restart app to properly load db
        NavigationHelper.restartApp(requireActivity());
    }

    private Uri getImportExportDataUri() {
        final String path = defaultPreferences.getString(importExportDataPathKey, null);
        return isBlank(path) ? null : Uri.parse(path);
    }

    private void saveLastImportExportDataUri(final Uri importExportDataUri) {
        final SharedPreferences.Editor editor = defaultPreferences.edit()
                .putString(importExportDataPathKey, importExportDataUri.toString());
        editor.apply();
    }

    private void showErrorSnackbar(final Throwable e, final String request) {
        ErrorUtil.showSnackbar(this, new ErrorInfo(e, UserAction.DATABASE_IMPORT_EXPORT, request));
    }

    private void createErrorNotification(final Throwable e, final String request) {
        ErrorUtil.createNotification(
                requireContext(),
                new ErrorInfo(e, UserAction.DATABASE_IMPORT_EXPORT, request)
        );
    }
}
