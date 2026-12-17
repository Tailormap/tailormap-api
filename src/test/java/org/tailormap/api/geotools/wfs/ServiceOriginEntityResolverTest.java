/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools.wfs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.xml.sax.InputSource;
import org.xml.sax.ext.DefaultHandler2;

class ServiceOriginEntityResolverTest {
  private static final URI SERVICE = URI.create("https://example.com/geoserver/wfs?SERVICE=WFS&REQUEST=GetFeature");

  /** Records the systemIds it gets and returns a marker. */
  private static class RecordingResolver extends DefaultHandler2 {
    private final List<String> systemIds = new ArrayList<>();
    private final InputSource marker = new InputSource();

    @Override
    public InputSource resolveEntity(String name, String publicId, String baseURI, String systemId) {
      systemIds.add(systemId);
      return marker;
    }
  }

  @ParameterizedTest(name = "#{index}: {0}")
  @CsvSource({
    "https://example.com/geoserver/wfs?service=WFS&request=DescribeFeatureType&typeName=a%3Ab",
    "https://example.com/schemas/a.xsd",
    "https://EXAMPLE.com:443/any/path?id=1",
  })
  void left_to_the_parser_on_the_service_origin(String systemId) throws Exception {
    RecordingResolver delegate = new RecordingResolver();
    assertNull(new ServiceOriginEntityResolver(SERVICE, delegate).resolveEntity(null, null, null, systemId));
    assertEquals(List.of(), delegate.systemIds);
  }

  @ParameterizedTest(name = "#{index}: {0}")
  @CsvSource({
    "http://example.com/schemas/a.xsd",
    "https://example.com:8443/schemas/a.xsd",
    "https://other.example.com/schemas/a.xsd",
    "https://example.com.evil.org/schemas/a.xsd",
    "http://schemas.opengis.net/gml/3.2.1/gml.xsd",
    "file:///etc/passwd",
    "jar:file:/app.jar!/schemas/a.xsd",
  })
  void passed_to_the_delegate_otherwise(String systemId) throws Exception {
    RecordingResolver delegate = new RecordingResolver();
    assertSame(
        delegate.marker,
        new ServiceOriginEntityResolver(SERVICE, delegate).resolveEntity(null, null, null, systemId));
    assertEquals(List.of(systemId), delegate.systemIds);
  }

  @ParameterizedTest(name = "#{index}: {0} {1}")
  @CsvSource({
    "https://example.com/schemas/a.xsd, b.xsd, true",
    "https://example.com/schemas/a.xsd, ../../../x.xsd, true",
    "https://other.example.com/schemas/a.xsd, b.xsd, false",
  })
  void relative_resolved_against_base(String baseURI, String systemId, boolean leftToParser) throws Exception {
    RecordingResolver delegate = new RecordingResolver();
    InputSource result =
        new ServiceOriginEntityResolver(SERVICE, delegate).resolveEntity(null, null, baseURI, systemId);
    assertEquals(leftToParser, result == null);
  }
}
