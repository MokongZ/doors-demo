package com.eda.connector.doors.oslc;

import com.eda.config.OslcProperties;
import com.eda.exception.EdaException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.SocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * OSLC HTTP 客户端（GET + RDF/XML 解析）。
 *
 * <p>要点：<b>代理默认直连</b>。JDK 在 macOS 上会从系统设置读到本地代理（例如安全客户端设的
 * {@code socksProxyHost=127.0.0.1}），若不显式直连，访问内网 DOORS 的请求会被劫持甚至直接失败。
 */
public class OslcClient {

    private final HttpClient http;
    private final String authorization;
    private final Duration requestTimeout;
    private final OslcProperties props;

    public OslcClient(String user, String password, OslcProperties props) {
        this.props = props;
        this.requestTimeout = Duration.ofSeconds(props.requestTimeoutSeconds());
        this.authorization = basicAuth(user, password);

        HttpClient.Builder builder =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(props.connectTimeoutSeconds()))
                        .followRedirects(HttpClient.Redirect.NORMAL)
                        .version(HttpClient.Version.HTTP_1_1);
        applyProxy(builder, props.proxy());
        if (props.insecureTls()) {
            applyInsecureTls(builder);
        }
        this.http = builder.build();
    }

    /** GET 并解析 RDF/XML */
    public OslcDocument getRdf(String url) {
        return RdfXml.parse(url, get(url, "application/rdf+xml"));
    }

    /** 原始 GET（返回正文）；非 2xx 抛 EdaException（带状态码与响应片段） */
    public String get(String url, String accept) {
        HttpRequest.Builder rb =
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(requestTimeout)
                        .header("Accept", accept)
                        .header("OSLC-Core-Version", "2.0")
                        .GET();
        if (authorization != null) {
            rb.header("Authorization", authorization);
        }
        try {
            HttpResponse<String> resp =
                    http.send(rb.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() / 100 != 2) {
                throw new EdaException(
                        "OSLC GET "
                                + url
                                + " -> HTTP "
                                + resp.statusCode()
                                + " body="
                                + snippet(resp.body()));
            }
            return resp.body();
        } catch (IOException e) {
            throw new EdaException("OSLC GET " + url + " failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EdaException("OSLC GET " + url + " interrupted", e);
        }
    }

    /** 连接自检（probe 用）：返回状态码 + 正文片段 */
    public String ping(String url) {
        return get(url, "application/rdf+xml, application/xml;q=0.9, */*;q=0.8");
    }

    public OslcProperties properties() {
        return props;
    }

    // ------------------------------------------------------------------

    /** 代理策略：NONE（显式直连）/ SYSTEM（交给 JVM 默认）/ host:port（HTTP 代理） */
    private static void applyProxy(HttpClient.Builder builder, String proxy) {
        String spec = proxy == null ? "NONE" : proxy.trim();
        if ("NONE".equalsIgnoreCase(spec)) {
            builder.proxy(new DirectProxySelector());
            return;
        }
        if ("SYSTEM".equalsIgnoreCase(spec)) {
            return; // 不设置 = 使用 ProxySelector.getDefault()
        }
        int idx = spec.lastIndexOf(':');
        if (idx <= 0) {
            throw new EdaException("invalid oslc proxy spec (expect NONE / SYSTEM / host:port): " + spec);
        }
        String host = spec.substring(0, idx);
        int port = Integer.parseInt(spec.substring(idx + 1));
        builder.proxy(ProxySelector.of(new InetSocketAddress(host, port)));
    }

    /** 信任所有证书（仅内网自签场景；会同时关闭 HttpClient 的主机名校验） */
    private static void applyInsecureTls(HttpClient.Builder builder) {
        System.setProperty("jdk.internal.httpclient.disableHostnameVerification", "true");
        try {
            TrustManager[] trustAll =
                    new TrustManager[] {
                        new X509TrustManager() {
                            @Override
                            public void checkClientTrusted(X509Certificate[] chain, String authType) {}

                            @Override
                            public void checkServerTrusted(X509Certificate[] chain, String authType) {}

                            @Override
                            public X509Certificate[] getAcceptedIssuers() {
                                return new X509Certificate[0];
                            }
                        }
                    };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, trustAll, new SecureRandom());
            builder.sslContext(ctx);
        } catch (Exception e) {
            throw new EdaException("cannot init insecure TLS context", e);
        }
    }

    private static String basicAuth(String user, String password) {
        if (user == null || user.isBlank() || password == null) {
            return null;
        }
        String token =
                Base64.getEncoder()
                        .encodeToString(
                                (user + ":" + password).getBytes(StandardCharsets.UTF_8));
        return "Basic " + token;
    }

    private static String snippet(String body) {
        if (body == null) {
            return "<empty>";
        }
        String oneLine = body.replaceAll("\\s+", " ").trim();
        return oneLine.length() > 300 ? oneLine.substring(0, 300) + "..." : oneLine;
    }

    /** 显式直连的 ProxySelector（不使用系统代理） */
    private static final class DirectProxySelector extends ProxySelector {
        @Override
        public List<Proxy> select(URI uri) {
            return List.of(Proxy.NO_PROXY);
        }

        @Override
        public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
            // 直连无代理，无需处理
        }
    }
}
