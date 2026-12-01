/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.configuration.base;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class SecurityHeadersConfigurationTest {
  private final Filter filter =
      new SecurityHeadersConfiguration().securityHeadersFilter().getFilter();

  private MockHttpServletResponse doFilter(MockFilterChain chain) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(new MockHttpServletRequest("GET", "/index.html"), response, chain);
    return response;
  }

  @Test
  void adds_security_headers() throws Exception {
    MockHttpServletResponse response = doFilter(new MockFilterChain());

    assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
    assertEquals("strict-origin-when-cross-origin", response.getHeader("Referrer-Policy"));
    assertEquals(SecurityHeadersConfiguration.PERMISSIONS_POLICY, response.getHeader("Permissions-Policy"));
    assertEquals("same-origin", response.getHeader("Cross-Origin-Resource-Policy"));
  }

  @Test
  void adds_security_headers_when_body_is_written() throws Exception {
    MockHttpServletResponse response = doFilter(new MockFilterChain(new HttpServlet() {
      @Override
      protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("text/html");
        resp.getWriter().write("<!doctype html>");
        resp.flushBuffer();
      }
    }));

    assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
    assertEquals("same-origin", response.getHeader("Cross-Origin-Resource-Policy"));
  }

  @Test
  void keeps_headers_already_set() throws Exception {
    MockHttpServletResponse response = doFilter(new MockFilterChain(new HttpServlet() {
      @Override
      protected void service(HttpServletRequest req, HttpServletResponse resp) {
        resp.setHeader("X-Content-Type-Options", "nosniff");
        resp.setHeader("Cross-Origin-Resource-Policy", "cross-origin");
        resp.setHeader("Referrer-Policy", "no-referrer");
      }
    }));

    assertEquals(List.of("nosniff"), response.getHeaders("X-Content-Type-Options"));
    assertEquals(List.of("cross-origin"), response.getHeaders("Cross-Origin-Resource-Policy"));
    assertEquals(List.of("no-referrer"), response.getHeaders("Referrer-Policy"));
  }
}
