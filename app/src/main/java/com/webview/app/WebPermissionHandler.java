package com.webview.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.webkit.PermissionRequest;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.util.Arrays;
import java.util.List;

/** Handles WebView permission callbacks on the UI thread, one microphone prompt at a time. */
final class WebPermissionHandler {
    // Preserve the existing WebView resources without implicitly accepting future ones.
    private static final List<String> SUPPORTED_RESOURCES = Arrays.asList(
            PermissionRequest.RESOURCE_AUDIO_CAPTURE, PermissionRequest.RESOURCE_VIDEO_CAPTURE,
            PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID, PermissionRequest.RESOURCE_MIDI_SYSEX);

    private final AppCompatActivity activity;
    private final ActivityResultLauncher<String> microphoneLauncher;
    private PermissionRequest pending;
    private AlertDialog siteDialog;
    private boolean permissionInFlight;

    WebPermissionHandler(AppCompatActivity activity) {
        this.activity = activity;
        microphoneLauncher = activity.registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    // Ignore a result restored for a previous Activity's WebView.
                    if (!permissionInFlight) return;
                    permissionInFlight = false;
                    finishPending(granted);
                });
    }

    void onRequest(PermissionRequest request) {
        String[] resources = request.getResources();
        List<String> requested = Arrays.asList(resources);
        if (activity.isFinishing() || activity.isDestroyed() || requested.isEmpty()
                || !SUPPORTED_RESOURCES.containsAll(requested)) {
            request.deny();
            return;
        }
        if (!requested.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
            request.grant(resources);
            return;
        }

        Uri origin = request.getOrigin();
        if (pending != null || permissionInFlight || origin == null || origin.getHost() == null
                || !"https".equalsIgnoreCase(origin.getScheme())) {
            request.deny();
            return;
        }

        pending = request;
        // Deep links and iframes can load other sites. App permission alone must not authorize them.
        Uri home = Uri.parse(BuildConfig.APP_URL);
        if ("https".equalsIgnoreCase(home.getScheme()) && origin.getHost().equalsIgnoreCase(home.getHost())
                && httpsPort(origin) == httpsPort(home)) {
            requestMicrophone();
        } else {
            siteDialog = new AlertDialog.Builder(activity)
                    .setMessage("允许 " + origin + " 使用麦克风吗？")
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> onSiteDecision(request, true))
                    .setNegativeButton(android.R.string.cancel, (dialog, which) -> onSiteDecision(request, false))
                    .setOnCancelListener(dialog -> onSiteDecision(request, false))
                    .show();
        }
    }

    private static int httpsPort(Uri uri) {
        return uri.getPort() == -1 ? 443 : uri.getPort();
    }

    private void onSiteDecision(PermissionRequest request, boolean allowed) {
        if (pending != request || siteDialog == null) return;
        dismissSiteDialog();
        if (allowed) {
            requestMicrophone();
        } else {
            denyPending();
        }
    }

    private void requestMicrophone() {
        if (activity.isFinishing() || activity.isDestroyed()) {
            denyPending();
            return;
        }
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            finishPending(true);
        } else {
            permissionInFlight = true;
            microphoneLauncher.launch(Manifest.permission.RECORD_AUDIO);
        }
    }

    void onCanceled(PermissionRequest request) {
        if (pending == request) {
            // A system dialog can outlive the document. Wait for its result before accepting another.
            clearPending();
        }
    }

    void denyPending() {
        finishPending(false);
    }

    private void finishPending(boolean allowed) {
        PermissionRequest request = pending;
        if (request == null) return;
        clearPending();
        if (allowed && !activity.isFinishing() && !activity.isDestroyed()) {
            String[] resources = request.getResources();
            request.grant(resources);
        } else {
            request.deny();
        }
    }

    private void clearPending() {
        pending = null;
        dismissSiteDialog();
    }

    private void dismissSiteDialog() {
        if (siteDialog != null) {
            siteDialog.dismiss();
            siteDialog = null;
        }
    }
}
