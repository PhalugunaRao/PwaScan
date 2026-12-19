
package com.ekincare.utils;


import static com.ekincare.utils.ReusableDownloadListenerKt.openDownloadedFile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.util.Base64;
import android.util.Log;
import org.json.JSONObject;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import androidx.core.content.FileProvider;


import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.DateFormat;
import java.util.Date;

public class JavaScriptInterfaceee {
    private CallbackListener callbackListener;
    private static volatile String fileMimeType;
    private Context context;

    public JavaScriptInterfaceee(Context context, CallbackListener callbackListener) {
        this.context = context;
        this.callbackListener = callbackListener;
    }

    public interface CallbackListener {
        void onNativewMethod(String data);
    }

    public void postMessage(String data) {
        callbackListener.onNativewMethod(data);
    }

    public void getBase64FromBlobData(String base64Data) throws IOException {
        convertBase64StringToFileAndStoreIt(base64Data);
    }

    public static String getBase64StringFromBlobUrl(String blobUrl, String mimeType) {
        if (blobUrl.startsWith("blob")) {
            fileMimeType = mimeType;
            return "javascript: var xhr = new XMLHttpRequest();" +
                    "xhr.open('GET', " + JSONObject.quote(blobUrl) + ", true);" +
                    "xhr.setRequestHeader('Content-type'," + JSONObject.quote(mimeType + ";charset=UTF-8") + ");" +
                    "xhr.responseType = 'blob';" +
                    "xhr.onload = function(e) {" +
                    "    if (this.status == 200) {" +
                    "        var blobFile = this.response;" +
                    "        var reader = new FileReader();" +
                    "        reader.readAsDataURL(blobFile);" +
                    "        reader.onloadend = function() {" +
                    "            base64data = reader.result;" +
                    "            ekincareBlobDownload.postMessage(base64data);" +
                    "        }" +
                    "    }" +
                    "};" +
                    "xhr.send();";
        }
        return "javascript: console.log('It is not a Blob URL');";
    }

    private void convertBase64StringToFileAndStoreIt(String base64PDf) throws IOException {
        final int notificationId = 1;
        String currentDateTime = DateFormat.getDateTimeInstance().format(new Date());
        String newTime = currentDateTime.replaceFirst(", ", "_").replaceAll(" ", "_").replaceAll(":", "-");
        final String fileMimeType = JavaScriptInterfaceee.fileMimeType;
        if (fileMimeType == null || !base64PDf.startsWith("data:" + fileMimeType + ";base64,")) {
            throw new IOException("Unexpected download type");
        }
        MimeTypeMap mimeTypeMap = MimeTypeMap.getSingleton();
        String extension = mimeTypeMap.getExtensionFromMimeType(fileMimeType);
        final File dwldsPath = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS) + "/" + newTime + "_." + extension);
        byte[] pdfAsBytes = Base64.decode(base64PDf.substring(base64PDf.indexOf(',') + 1), Base64.DEFAULT);
        try (FileOutputStream os = new FileOutputStream(dwldsPath)) {
            os.write(pdfAsBytes);
        }
        if (dwldsPath.exists()) {
            Intent intent = new Intent();
            intent.setAction(Intent.ACTION_VIEW);
            Uri apkURI = FileProvider.getUriForFile(context, context.getApplicationContext().getPackageName() + ".fileprovider", dwldsPath);
            intent.setDataAndType(apkURI, MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            PendingIntent pendingIntent = PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_CANCEL_CURRENT);
            String CHANNEL_ID = "MYCHANNEL";
            final NotificationManager notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel notificationChannel = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                notificationChannel = new NotificationChannel(CHANNEL_ID, "name", NotificationManager.IMPORTANCE_LOW);
            }
            Notification notification = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                notification = new Notification.Builder(context, CHANNEL_ID)
                        .setContentText(newTime + "_." + extension)
                        .setContentTitle("File downloaded")
                        .setContentIntent(pendingIntent)
                        .setChannelId(CHANNEL_ID)
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .build();
            }
            if (notificationManager != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    notificationManager.createNotificationChannel(notificationChannel);
                }
                notificationManager.notify(notificationId, notification);
            }
        }
        context.getMainExecutor().execute(() -> {
            Toast.makeText(context, "FILE DOWNLOADED!", Toast.LENGTH_SHORT).show();
            openDownloadedFile(context, dwldsPath, fileMimeType);
        });
    }
}







