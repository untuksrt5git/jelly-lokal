package me.champdev.weblock;

import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ProtocolException;
import java.net.Proxy;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * HttpURLConnection-compatible GET backed by OkHttp with a DNS implementation
 * that can return only the IP addresses already checked by DownloadNetworkPolicy.
 * The URL hostname remains unchanged, preserving TLS SNI and certificate checks.
 */
final class PinnedHttpURLConnection extends HttpURLConnection {
    private final Request.Builder request;
    private final OkHttpClient.Builder clientBuilder;
    private Response response;
    private Call call;
    private int connectTimeoutMs = 15000;
    private int readTimeoutMs = 30000;

    PinnedHttpURLConnection(URL url, InetAddress[] validatedAddresses) {
        super(url);
        final PinnedDownloadDns pinnedDns = new PinnedDownloadDns(url.getHost(), validatedAddresses);
        this.request = new Request.Builder().url(url.toExternalForm()).get();
        this.clientBuilder = new OkHttpClient.Builder()
                .dns(new Dns() {
                    @Override public List<InetAddress> lookup(String hostname) throws UnknownHostException {
                        return pinnedDns.lookup(hostname);
                    }
                })
                .proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false);
    }

    @Override public void setConnectTimeout(int timeout) {
        if (timeout < 0) throw new IllegalArgumentException("timeout < 0");
        connectTimeoutMs = timeout;
    }

    @Override public void setReadTimeout(int timeout) {
        if (timeout < 0) throw new IllegalArgumentException("timeout < 0");
        readTimeoutMs = timeout;
    }

    @Override public void setRequestProperty(String key, String value) {
        if (connected) throw new IllegalStateException("Already connected");
        request.header(key, value);
    }

    @Override public void addRequestProperty(String key, String value) {
        if (connected) throw new IllegalStateException("Already connected");
        request.addHeader(key, value);
    }

    @Override public void setRequestMethod(String method) throws ProtocolException {
        if (!"GET".equalsIgnoreCase(method))
            throw new ProtocolException("Downloads support GET only");
    }

    @Override public void connect() throws IOException {
        if (connected) return;
        OkHttpClient client = clientBuilder
                .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                .connectionPool(new ConnectionPool(0, 1, TimeUnit.NANOSECONDS))
                .build();
        call = client.newCall(request.build());
        response = call.execute();
        connected = true;
        responseCode = response.code();
    }

    @Override public int getResponseCode() throws IOException {
        connect();
        return response.code();
    }

    @Override public String getResponseMessage() throws IOException {
        connect();
        return response.message();
    }

    @Override public String getHeaderField(String name) {
        try {
            connect();
            return response.header(name);
        } catch (IOException failure) {
            return null;
        }
    }

    @Override public String getHeaderField(int index) {
        try {
            connect();
            if (index < 0 || index >= response.headers().size()) return null;
            return response.headers().value(index);
        } catch (IOException failure) {
            return null;
        }
    }

    @Override public String getHeaderFieldKey(int index) {
        try {
            connect();
            if (index < 0 || index >= response.headers().size()) return null;
            return response.headers().name(index);
        } catch (IOException failure) {
            return null;
        }
    }

    @Override public Map<String, List<String>> getHeaderFields() {
        try {
            connect();
            return response.headers().toMultimap();
        } catch (IOException failure) {
            return java.util.Collections.emptyMap();
        }
    }

    @Override public long getContentLengthLong() {
        try {
            connect();
            ResponseBody body = response.body();
            return body == null ? -1L : body.contentLength();
        } catch (IOException failure) {
            return -1L;
        }
    }

    @Override public int getContentLength() {
        long length = getContentLengthLong();
        return length > Integer.MAX_VALUE || length < 0 ? -1 : (int) length;
    }

    @Override public InputStream getInputStream() throws IOException {
        connect();
        if (response.code() >= 400) throw new FileNotFoundException("HTTP " + response.code());
        ResponseBody body = response.body();
        if (body == null) throw new IOException("Empty HTTP response body");
        return body.byteStream();
    }

    @Override public InputStream getErrorStream() {
        try {
            connect();
            if (response.code() < 400 || response.body() == null) return null;
            return response.body().byteStream();
        } catch (IOException failure) {
            return null;
        }
    }

    @Override public void disconnect() {
        if (call != null) call.cancel();
        if (response != null) response.close();
        connected = false;
    }

    @Override public boolean usingProxy() {
        return false;
    }
}
