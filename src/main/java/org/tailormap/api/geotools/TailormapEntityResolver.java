/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools;

import java.io.IOException;
import java.net.URI;
import java.util.regex.Pattern;
import org.geotools.util.PreventLocalEntityResolver;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * {@link PreventLocalEntityResolver} which leaves fetching an allowed http(s) schema to the parser, like GeoTools 35.1
 * did.
 *
 * <p>Since GeoTools 35.2 (GEOT-7938) {@link PreventLocalEntityResolver} fetches an allowed http(s) schema itself, to
 * check the target of each redirect, but without the credentials of the service. When parsing a WFS 2.0.0 GetFeature
 * response, GeoTools fetches the schema from its {@code schemaLocation} (a DescribeFeatureType request or a static
 * {@code .xsd}, and the schemas these include or import). For a WFS that requires authentication this fails with HTTP
 * status 401. When the entity resolver returns {@code null}, the parser fetches the schema with the HTTP client of the
 * WFS data store, which sends the credentials, but follows redirects without checking them.
 *
 * <p>The 401 for a secured service was accepted when GEOT-7938 was reviewed
 * (https://github.com/geotools/geotools/pull/5781): {@code gt-metadata} can't use the GeoTools HTTP client, and a
 * reviewer suggested handling this in the application. Which http(s) URIs are allowed is a heuristic of GeoTools
 * (GEOT-7922 added DescribeFeatureType URLs), not a rule of the WFS specification, which allows any URI.
 *
 * <p>TODO: remove when GeoTools fetches schemas for a WFS with the HTTP client of the WFS data store itself.
 */
public class TailormapEntityResolver extends PreventLocalEntityResolver {
  public static final TailormapEntityResolver INSTANCE = new TailormapEntityResolver();

  /** Same as in {@link PreventLocalEntityResolver}, but only http(s). */
  private static final Pattern ALLOWED_HTTP_URIS = Pattern.compile("(?i)https?:[^?#;]*\\.xsd");

  /** Same as in {@link PreventLocalEntityResolver}. */
  private static final Pattern DESCRIBE_FEATURE_TYPE_URL = Pattern.compile(
      "^https?://[^?#;]*\\?(?:[^#;]*[&;])?request=DescribeFeatureType(?:[&;]|$).*", Pattern.CASE_INSENSITIVE);

  protected TailormapEntityResolver() {
    super();
  }

  @Override
  public InputSource resolveEntity(String name, String publicId, String baseURI, String systemId)
      throws SAXException, IOException {
    String uri = absolutize(baseURI, systemId);
    if (uri != null
        && (ALLOWED_HTTP_URIS.matcher(uri).matches()
            || DESCRIBE_FEATURE_TYPE_URL.matcher(uri).matches())) {
      return null;
    }
    return super.resolveEntity(name, publicId, baseURI, systemId);
  }

  /** The absolute URI of a systemId, or {@code null} when it can't be made absolute. */
  private static String absolutize(String baseURI, String systemId) {
    if (systemId == null) {
      return null;
    }
    try {
      URI uri = URI.create(systemId);
      if (uri.isAbsolute()) {
        return systemId;
      }
      return baseURI == null ? null : URI.create(baseURI).resolve(uri).toString();
    } catch (IllegalArgumentException e) {
      return null;
    }
  }
}
