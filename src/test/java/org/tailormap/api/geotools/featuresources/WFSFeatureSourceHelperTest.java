/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools.featuresources;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import mockwebserver3.junit5.StartStop;
import okhttp3.Credentials;
import okhttp3.Headers;
import org.geotools.api.data.DataStore;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.util.factory.GeoTools;
import org.geotools.util.factory.Hints;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.tailormap.api.configuration.GeoToolsConfiguration;
import org.tailormap.api.persistence.TMFeatureSource;
import org.tailormap.api.persistence.json.ServiceAuthentication;
import org.xml.sax.EntityResolver;

class WFSFeatureSourceHelperTest {

  @ParameterizedTest(name = "#{index}: {0} -> {1}")
  @CsvSource({
    "https://example.com/wfs, 2.0.0",
    "https://example.com/wfs?, 2.0.0",
    "https://example.com/wfs?service=WFS, 2.0.0",
    "https://example.com/wfs?service=WFS&request=GetCapabilities, 2.0.0",
    "https://example.com/wfs?VERSION=2.0.0, 2.0.0",
    "https://example.com/wfs?service=WFS&VERSION=1.1.0, 1.1.0",
    "https://example.com/wfs?version=1.1.0, 1.1.0",
    "https://example.com/wfs?Version=1.0.0, 1.0.0",
    "https://example.com/wfs?VERSION=2.0, 2.0.0",
    "https://example.com/wfs?VERSION=3.0.0, 2.0.0",
    "https://example.com/wfs?VERSION=, 2.0.0",
  })
  void get_wfs_version(String url, String expectedVersion) {
    assertEquals(expectedVersion, WFSFeatureSourceHelper.getWFSVersion(url));
  }

  private static final String USERNAME = "user";
  private static final String PASSWORD = "secret";

  private static final String CAPABILITIES = """
<?xml version="1.0" encoding="UTF-8"?>
<wfs:WFS_Capabilities version="2.0.0" xmlns:wfs="http://www.opengis.net/wfs/2.0"
xmlns:ows="http://www.opengis.net/ows/1.1" xmlns:fes="http://www.opengis.net/fes/2.0"
xmlns:xlink="http://www.w3.org/1999/xlink" xmlns:test="http://test">
<ows:OperationsMetadata>
<ows:Operation name="GetCapabilities">
<ows:DCP><ows:HTTP><ows:Get xlink:href="{url}"/></ows:HTTP></ows:DCP>
</ows:Operation>
<ows:Operation name="DescribeFeatureType">
<ows:DCP><ows:HTTP><ows:Get xlink:href="{url}"/></ows:HTTP></ows:DCP>
<ows:Parameter name="outputFormat"><ows:AllowedValues><ows:Value>text/xml; subtype=gml/3.2</ows:Value></ows:AllowedValues></ows:Parameter>
</ows:Operation>
<ows:Operation name="GetFeature">
<ows:DCP><ows:HTTP><ows:Get xlink:href="{url}"/></ows:HTTP></ows:DCP>
<ows:Parameter name="outputFormat"><ows:AllowedValues><ows:Value>application/gml+xml; version=3.2</ows:Value></ows:AllowedValues></ows:Parameter>
</ows:Operation>
</ows:OperationsMetadata>
<wfs:FeatureTypeList>
<wfs:FeatureType>
<wfs:Name>test:roads</wfs:Name>
<wfs:Title>Roads</wfs:Title>
<wfs:DefaultCRS>urn:ogc:def:crs:EPSG::28992</wfs:DefaultCRS>
<ows:WGS84BoundingBox>
<ows:LowerCorner>3.0 50.0</ows:LowerCorner><ows:UpperCorner>7.0 54.0</ows:UpperCorner>
</ows:WGS84BoundingBox>
</wfs:FeatureType>
</wfs:FeatureTypeList>
</wfs:WFS_Capabilities>
""";

  private static final String DESCRIBE_FEATURE_TYPE = """
<?xml version="1.0" encoding="UTF-8"?>
<xsd:schema xmlns:xsd="http://www.w3.org/2001/XMLSchema" xmlns:gml="http://www.opengis.net/gml/3.2"
xmlns:test="http://test" targetNamespace="http://test" elementFormDefault="qualified">
<xsd:import namespace="http://www.opengis.net/gml/3.2"
schemaLocation="http://schemas.opengis.net/gml/3.2.1/gml.xsd"/>
<xsd:complexType name="roadsType">
<xsd:complexContent>
<xsd:extension base="gml:AbstractFeatureType">
<xsd:sequence>
<xsd:element name="name" type="xsd:string" minOccurs="0"/>
</xsd:sequence>
</xsd:extension>
</xsd:complexContent>
</xsd:complexType>
<xsd:element name="roads" type="test:roadsType" substitutionGroup="gml:AbstractFeature"/>
</xsd:schema>
""";

  private static final String GET_FEATURE = """
<?xml version="1.0" encoding="UTF-8"?>
<wfs:FeatureCollection xmlns:wfs="http://www.opengis.net/wfs/2.0" xmlns:gml="http://www.opengis.net/gml/3.2"
xmlns:test="http://test" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
xsi:schemaLocation="http://test {schemaLocation}"
numberMatched="1" numberReturned="1" timeStamp="2026-12-17T12:00:00Z">
<wfs:member><test:roads gml:id="roads.1"><test:name>A1</test:name></test:roads></wfs:member>
</wfs:FeatureCollection>
""";

  /** A WFS which requires HTTP Basic authentication for every request. */
  private static class SecuredWFSDispatcher extends Dispatcher {
    private final List<RecordedRequest> unauthorizedRequests = new ArrayList<>();
    private String url;
    private String schemaLocation;

    @Override
    public MockResponse dispatch(RecordedRequest request) {
      if (!Credentials.basic(USERNAME, PASSWORD)
          .equals(request.getHeaders().get("Authorization"))) {
        unauthorizedRequests.add(request);
        return new MockResponse.Builder().code(401).build();
      }
      if (request.getUrl().encodedPath().equals("/schemas/roads.xsd")) {
        return xml(DESCRIBE_FEATURE_TYPE);
      }
      String wfsRequest = request.getUrl().queryParameterNames().stream()
          .filter("request"::equalsIgnoreCase)
          .map(name -> request.getUrl().queryParameter(name))
          .findFirst()
          .orElse(null);
      String body =
          switch (wfsRequest) {
            case "GetCapabilities" -> CAPABILITIES;
            case "DescribeFeatureType" -> DESCRIBE_FEATURE_TYPE;
            case "GetFeature" -> GET_FEATURE;
            case null, default -> null;
          };
      if (body == null) {
        return new MockResponse.Builder().code(400).build();
      }
      return xml(body.replace("{schemaLocation}", schemaLocation).replace("{url}", url));
    }

    private static MockResponse xml(String body) {
      return new MockResponse.Builder()
          .headers(new Headers(new String[] {"Content-Type", "application/xml"}))
          .body(body)
          .build();
    }
  }

  @StartStop
  private final MockWebServer server = new MockWebServer();

  private final SecuredWFSDispatcher dispatcher = new SecuredWFSDispatcher();

  private EntityResolver previousEntityResolver;

  /** Use the entity resolver of the application, see {@link GeoToolsConfiguration}. */
  @BeforeEach
  void setEntityResolver() {
    previousEntityResolver = GeoTools.getEntityResolver(null);
    GeoTools.init(new Hints(Hints.ENTITY_RESOLVER, GeoToolsConfiguration.ENTITY_RESOLVER));
  }

  @AfterEach
  void restoreEntityResolver() {
    GeoTools.init(new Hints(Hints.ENTITY_RESOLVER, previousEntityResolver));
  }

  /**
   * GeoTools fetches the schema in the {@code schemaLocation} of a WFS 2.0.0 GetFeature response, which can be a
   * DescribeFeatureType request (GeoServer) or a static schema. For a secured WFS it must send the credentials.
   */
  @ParameterizedTest(name = "#{index}: {0}")
  @CsvSource({
    "'{url}?service=WFS&amp;version=2.0.0&amp;request=DescribeFeatureType&amp;typeName=test%3Aroads'",
    "/schemas/roads.xsd",
  })
  void read_features_from_secured_wfs_2_0_0(String schemaLocation) throws Exception {
    server.setDispatcher(dispatcher);
    dispatcher.url = server.url("/wfs").toString();
    dispatcher.schemaLocation =
        schemaLocation.startsWith("/") ? server.url(schemaLocation).toString() : schemaLocation;

    TMFeatureSource tmfs = new TMFeatureSource()
        .setProtocol(TMFeatureSource.Protocol.WFS)
        .setUrl(dispatcher.url)
        .setAuthentication(new ServiceAuthentication()
            .method(ServiceAuthentication.MethodEnum.PASSWORD)
            .username(USERNAME)
            .password(PASSWORD));

    DataStore ds = new WFSFeatureSourceHelper().createDataStore(tmfs, null);
    List<String> names = new ArrayList<>();
    try (SimpleFeatureIterator it =
        ds.getFeatureSource(ds.getTypeNames()[0]).getFeatures().features()) {
      while (it.hasNext()) {
        SimpleFeature feature = it.next();
        names.add((String) feature.getAttribute("name"));
      }
    } finally {
      ds.dispose();
    }
    assertEquals(
        List.of(),
        dispatcher.unauthorizedRequests.stream()
            .map(r -> r.getUrl().toString())
            .toList());
    assertEquals(List.of("A1"), names);
  }
}
