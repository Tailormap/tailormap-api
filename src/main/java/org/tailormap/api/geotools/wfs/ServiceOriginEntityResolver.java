/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools.wfs;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.ext.EntityResolver2;

/**
 * Entity resolver for parsing the GetFeature response of a WFS that requires authentication, which leaves fetching a
 * schema from the origin (scheme, host and port) of the WFS to the parser, and passes everything else to the entity
 * resolver it replaces.
 *
 * <p>Since GeoTools 35.2 (GEOT-7938) {@code PreventLocalEntityResolver} fetches an allowed http(s) schema itself, to
 * check the target of each redirect, but without the credentials of the service. A WFS 2.0.0 GetFeature response
 * references its schema with {@code xsi:schemaLocation}, with GeoServer a DescribeFeatureType request, which then fails
 * with HTTP status 401 for a WFS that requires authentication. When this resolver returns {@code null}, the parser
 * fetches the schema with the HTTP client of the WFS data store, which sends the credentials (and follows redirects
 * without checking them). Only the origin of the WFS gets this: the credentials are sent there anyway, and schemas on
 * other hosts are fetched by the replaced resolver, with its checks and without the credentials.
 *
 * <p>Any path on the origin of the WFS is allowed, not only the {@code .xsd} and DescribeFeatureType URLs that
 * {@code PreventLocalEntityResolver} allows: the WFS specification allows any URI as {@code schemaLocation}.
 *
 * <p>TODO: remove when GeoTools fetches schemas for a WFS with the HTTP client of the WFS data store itself.
 */
public class ServiceOriginEntityResolver implements EntityResolver2 {
  private final URI serviceUri;
  private final EntityResolver2 delegate;

  /**
   * @param serviceUri a URL of the WFS, such as the GetFeature request URL
   * @param delegate the entity resolver for all URIs not on the origin of the WFS
   */
  public ServiceOriginEntityResolver(URI serviceUri, EntityResolver2 delegate) {
    this.serviceUri = serviceUri;
    this.delegate = delegate;
  }

  @Override
  public @Nullable InputSource resolveEntity(@Nullable String publicId, @Nullable String systemId)
      throws SAXException, IOException {
    return resolveEntity(null, publicId, null, systemId);
  }

  @Override
  public @Nullable InputSource resolveEntity(
      @Nullable String name, @Nullable String publicId, @Nullable String baseURI, @Nullable String systemId)
      throws SAXException, IOException {
    URI uri = absolutize(baseURI, systemId);
    if (uri != null && isServiceOrigin(uri)) {
      return null;
    }
    return delegate.resolveEntity(name, publicId, baseURI, systemId);
  }

  @Override
  public @Nullable InputSource getExternalSubset(String name, @Nullable String baseURI)
      throws SAXException, IOException {
    return delegate.getExternalSubset(name, baseURI);
  }

  private boolean isServiceOrigin(URI uri) {
    return uri.getScheme() != null
        && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
        && uri.getScheme().equalsIgnoreCase(serviceUri.getScheme())
        && uri.getHost() != null
        && uri.getHost().equalsIgnoreCase(serviceUri.getHost())
        && port(uri) == port(serviceUri);
  }

  private static int port(URI uri) {
    if (uri.getPort() != -1) {
      return uri.getPort();
    }
    return "https".equals(uri.getScheme().toLowerCase(Locale.ROOT)) ? 443 : 80;
  }

  /** The absolute URI of a systemId, or {@code null} when it can't be made absolute. */
  private static @Nullable URI absolutize(@Nullable String baseURI, @Nullable String systemId) {
    if (systemId == null) {
      return null;
    }
    try {
      URI uri = new URI(systemId);
      if (uri.isAbsolute()) {
        return uri;
      }
      return baseURI == null ? null : new URI(baseURI).resolve(uri);
    } catch (URISyntaxException | IllegalArgumentException e) {
      return null;
    }
  }
}
