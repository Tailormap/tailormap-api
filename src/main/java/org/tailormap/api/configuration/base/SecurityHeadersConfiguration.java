/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.configuration.base;

import java.util.List;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.header.writers.CrossOriginResourcePolicyHeaderWriter;
import org.springframework.security.web.header.writers.PermissionsPolicyHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.XContentTypeOptionsHeaderWriter;

/**
 * Adds security response headers to all responses, including the static frontend files (index.html, JS, CSS, Cesium)
 * which are not covered by a Spring Security filter chain. See HTM-2430.
 *
 * <p>Only headers which need no configuration and don't break anything are added:
 *
 * <ul>
 *   <li>{@code X-Content-Type-Options: nosniff}
 *   <li>{@code Referrer-Policy: strict-origin-when-cross-origin}: the browser default, set explicitly
 *   <li>{@code Permissions-Policy}: only disables features nothing uses. Geolocation, fullscreen and the clipboard are
 *       deliberately not listed: their default allowlist is already {@code self}, and listing them as {@code (self)} is
 *       stricter than the default because it also stops delegating them to a cross-origin iframe with the {@code allow}
 *       attribute. {@code camera=()} only blocks {@code getUserMedia()}, not taking a picture with a file input.
 *   <li>{@code Cross-Origin-Resource-Policy: same-origin}: other sites can't load Tailormap resources with
 *       {@code <img>}, {@code <script>} etc. Does not affect navigation, embedding in an iframe or CORS requests.
 * </ul>
 *
 * <p>Not added because it would break things or needs configuration: {@code Cross-Origin-Opener-Policy} (breaks the
 * OAuth login popup of an extension which reports back via {@code window.opener}), {@code Cross-Origin-Embedder-Policy}
 * and CSP {@code frame-ancestors} (embedding needs a configurable allowlist).
 *
 * <p>The header writers only write a header when the response does not already have it, so headers set by Spring
 * Security for the API or by a controller (such as the proxy and attachments) are kept.
 */
@Configuration
public class SecurityHeadersConfiguration {
  static final String PERMISSIONS_POLICY =
      "camera=(), microphone=(), payment=(), usb=(), serial=(), hid=(), midi=(), display-capture=()";

  @Bean
  public FilterRegistrationBean<HeaderWriterFilter> securityHeadersFilter() {
    CrossOriginResourcePolicyHeaderWriter corpWriter = new CrossOriginResourcePolicyHeaderWriter();
    corpWriter.setPolicy(CrossOriginResourcePolicyHeaderWriter.CrossOriginResourcePolicy.SAME_ORIGIN);

    HeaderWriterFilter filter = new HeaderWriterFilter(List.of(
        new XContentTypeOptionsHeaderWriter(),
        new ReferrerPolicyHeaderWriter(
            ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN),
        new PermissionsPolicyHeaderWriter(PERMISSIONS_POLICY),
        corpWriter));

    FilterRegistrationBean<HeaderWriterFilter> registration = new FilterRegistrationBean<>(filter);
    registration.setName("securityHeadersFilter");
    registration.addUrlPatterns("/*");
    return registration;
  }
}
