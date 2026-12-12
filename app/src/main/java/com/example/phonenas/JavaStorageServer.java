package com.example.phonenas;

import android.util.Base64;
import fi.iki.elonen.NanoHTTPD;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class JavaStorageServer extends NanoHTTPD {

    private final File rootDir;
    private final String expectedAuthHeader;

    public JavaStorageServer(int port, File rootDir, String username, String password) {
        super("0.0.0.0", port);
        this.rootDir = rootDir;
        String token = username + ":" + password;
        this.expectedAuthHeader = "Basic " + Base64.encodeToString(
                token.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    @Override
    public Response serve(IHTTPSession session) {
        // 1. HTTP Basic Authentication Check
        String authHeader = session.getHeaders().get("authorization");
        if (authHeader == null || !authHeader.equals(expectedAuthHeader)) {
            Response unauthorized = newFixedLengthResponse(
                    Response.Status.UNAUTHORIZED, MIME_PLAINTEXT, "Authentication Required");
            unauthorized.addHeader("WWW-Authenticate", "Basic realm=\"PhoneNAS\"");
            return unauthorized;
        }

        try {
            Method method = session.getMethod();
            String uri = session.getUri();
            File target = resolveSafeFile(uri);

            if (target == null) {
                return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Access Denied");
            }

            // 2. Handle POST Actions (File Upload, Create Folder, Delete)
            if (Method.POST.equals(method)) {
                Map<String, String> files = new HashMap<>();
                session.parseBody(files);
                Map<String, String> params = session.getParms();
                String action = params.get("action");

                if ("mkdir".equals(action)) {
                    String folderName = params.get("folderName");
                    if (folderName != null && !folderName.trim().isEmpty()) {
                        File newDir = new File(target, folderName.trim()).getCanonicalFile();
                        if (newDir.getPath().startsWith(rootDir.getCanonicalPath())) {
                            newDir.mkdirs();
                        }
                    }
                    return redirect(uri);
                } else if ("delete".equals(action)) {
                    String itemName = params.get("itemName");
                    if (itemName != null && !itemName.isEmpty()) {
                        File toDelete = new File(target, itemName).getCanonicalFile();
                        if (toDelete.getPath().startsWith(rootDir.getCanonicalPath())
                                && !toDelete.equals(rootDir.getCanonicalFile())) {
                            deleteRecursive(toDelete);
                        }
                    }
                    return redirect(uri);
                } else if (files.containsKey("uploadFile")) {
                    String tempFilePath = files.get("uploadFile");
                    String originalFileName = params.get("uploadFile");
                    if (tempFilePath != null && originalFileName != null && !originalFileName.isEmpty()) {
                        File destFile = new File(target, new File(originalFileName).getName());
                        copyFile(new File(tempFilePath), destFile);
                    }
                    return redirect(uri);
                }
            }

            // 3. Handle GET (Directory Listing or File Download / Range Streaming)
            if (!target.exists()) {
                return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not Found");
            }

            if (target.isFile()) {
                return serveFileWithRange(session, target);
            }

            return renderDirectoryHtml(uri, target);

        } catch (Exception e) {
            return newFixedLengthResponse(
                    Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Server Error: " + e.getMessage());
        }
    }

    private Response serveFileWithRange(IHTTPSession session, File file) throws IOException {
        String mime = getMimeTypeForFile(file.getName());
        long fileLen = file.length();
        String rangeHeader = session.getHeaders().get("range");

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            long startFrom = 0;
            long endAt = fileLen - 1;
            String rangeValue = rangeHeader.substring("bytes=".length());
            int minus = rangeValue.indexOf('-');
            if (minus > 0) {
                startFrom = Long.parseLong(rangeValue.substring(0, minus));
                if (minus < rangeValue.length() - 1) {
                    endAt = Long.parseLong(rangeValue.substring(minus + 1));
                }
            }
            if (startFrom >= fileLen) {
                Response res = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "");
                res.addHeader("Content-Range", "bytes */" + fileLen);
                return res;
            }
            long newLen = endAt - startFrom + 1;
            FileInputStream fis = new FileInputStream(file);
            long skipped = fis.skip(startFrom);
            if (skipped < startFrom) {
                fis.close();
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Stream seek failed");
            }
            Response res = newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, fis, newLen);
            res.addHeader("Accept-Ranges", "bytes");
            res.addHeader("Content-Length", String.valueOf(newLen));
            res.addHeader("Content-Range", "bytes " + startFrom + "-" + endAt + "/" + fileLen);
            return res;
        }

        FileInputStream fis = new FileInputStream(file);
        Response res = newFixedLengthResponse(Response.Status.OK, mime, fis, fileLen);
        res.addHeader("Accept-Ranges", "bytes");
        res.addHeader("Content-Length", String.valueOf(fileLen));
        if ("application/octet-stream".equals(mime)) {
            res.addHeader("Content-Disposition", "attachment; filename=\"" + file.getName() + "\"");
        }
        return res;
    }

    private Response renderDirectoryHtml(String uri, File dir) throws Exception {
        String cleanUri = uri.endsWith("/") ? uri : uri + "/";
        File[] children = dir.listFiles();
        if (children != null) {
            Arrays.sort(children, (a, b) -> {
                if (a.isDirectory() != b.isDirectory()) {
                    return a.isDirectory() ? -1 : 1;
                }
                return a.getName().compareToIgnoreCase(b.getName());
            });
        }

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html><head><meta charset='utf-8'>")
          .append("<meta name='viewport' content='width=device-width, initial-scale=1'>")
          .append("<title>PhoneNAS - ").append(escapeHtml(cleanUri)).append("</title>")
          .append("<style>")
          .append("body{font-family:system-ui,sans-serif;background:#121417;color:#e6e8ec;max-width:900px;margin:24px auto;padding:0 16px;}")
          .append("h2{color:#fff;word-break:break-all;} .bar{display:flex;gap:10px;flex-wrap:wrap;background:#1e2228;padding:14px;border-radius:10px;margin-bottom:18px;}")
          .append("input,button{padding:8px 12px;border-radius:6px;border:1px solid #343a44;background:#262b33;color:#fff;}")
          .append("button{background:#2b6cb0;border:none;cursor:pointer;font-weight:600;} button.del{background:#9b2c2c;padding:4px 8px;font-size:12px;}")
          .append("table{width:100%;border-collapse:collapse;background:#1e2228;border-radius:10px;overflow:hidden;}")
          .append("th,td{padding:11px 14px;text-align:left;border-bottom:1px solid #2a2f38;} a{color:#63b3ed;text-decoration:none;font-weight:500;}")
          .append("</style></head><body>");

        sb.append("<h2>Index of ").append(escapeHtml(cleanUri)).append("</h2>");

        // Upload & New Folder Bar
        sb.append("<div class='bar'>")
          .append("<form method='post' enctype='multipart/form-data' action='").append(escapeHtml(cleanUri)).append("'>")
          .append("<input type='file' name='uploadFile' required> ")
          .append("<button type='submit'>Upload File</button></form>")
          .append("<form method='post' action='").append(escapeHtml(cleanUri)).append("'>")
          .append("<input type='hidden' name='action' value='mkdir'>")
          .append("<input type='text' name='folderName' placeholder='New folder name' required> ")
          .append("<button type='submit'>Create Folder</button></form>")
          .append("</div>");

        sb.append("<table><tr><th>Name</th><th>Size</th><th>Modified</th><th>Action</th></tr>");

        if (!"/".equals(cleanUri)) {
            String parentUri = cleanUri.substring(0, cleanUri.length() - 1);
            int lastSlash = parentUri.lastIndexOf('/');
            parentUri = lastSlash <= 0 ? "/" : parentUri.substring(0, lastSlash + 1);
            sb.append("<tr><td colspan='4'><a href='").append(parentUri).append("'>.. (Parent Directory)</a></td></tr>");
        }

        if (children != null) {
            for (File f : children) {
                if (f.getName().startsWith(".")) continue;
                String encodedName = URLEncoder.encode(f.getName(), "UTF-8").replace("+", "%20");
                String href = cleanUri + encodedName + (f.isDirectory() ? "/" : "");
                String sizeStr = f.isDirectory() ? "Folder" : formatSize(f.length());
                String dateStr = sdf.format(new Date(f.lastModified()));

                sb.append("<tr><td><a href='").append(href).append("'>")
                  .append(f.isDirectory() ? "[DIR] " : "")
                  .append(escapeHtml(f.getName())).append("</a></td>")
                  .append("<td>").append(sizeStr).append("</td>")
                  .append("<td>").append(dateStr).append("</td>")
                  .append("<td><form method='post' action='").append(escapeHtml(cleanUri))
                  .append("' onsubmit='return confirm(\"Delete ").append(escapeHtml(f.getName())).append("?\")'>")
                  .append("<input type='hidden' name='action' value='delete'>")
                  .append("<input type='hidden' name='itemName' value='").append(escapeHtml(f.getName())).append("'>")
                  .append("<button type='submit' class='del'>Delete</button></form></td></tr>");
            }
        }

        sb.append("</table></body></html>");
        return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", sb.toString());
    }

    private File resolveSafeFile(String uri) throws IOException {
        String cleanPath = uri.startsWith("/") ? uri.substring(1) : uri;
        File candidate = new File(rootDir, cleanPath).getCanonicalFile();
        String rootPath = rootDir.getCanonicalPath();
        if (candidate.getPath().equals(rootPath) || candidate.getPath().startsWith(rootPath + File.separator)) {
            return candidate;
        }
        return null;
    }

    private Response redirect(String location) {
        Response res = newFixedLengthResponse(Response.Status.REDIRECT, MIME_PLAINTEXT, "");
        res.addHeader("Location", location);
        return res;
    }

    private void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) {
                out.write(buf, 0, len);
            }
        }
    }

    private void deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        file.delete();
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        int exp = (int) (Math.log(bytes) / Math.log(1024));
        char pre = "KMGTPE".charAt(exp - 1);
        return String.format(Locale.US, "%.1f %sB", bytes / Math.pow(1024, exp), pre);
    }

    private String escapeHtml(String text) {
        return text.replace("&", "&amp;")
                   .replace("<", "&lt;")
                   .replace(">", "&gt;")
                   .replace("\"", "&quot;")
                   .replace("'", "&#39;");
    }
}
