/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools.wfs;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.Locale;
import net.opengis.fes20.FilterCapabilitiesType;
import net.opengis.ows11.DomainType;
import net.opengis.wfs20.WFSCapabilitiesType;
import org.geotools.data.wfs.internal.GetFeatureRequest;
import org.geotools.data.wfs.internal.GetFeatureResponse;
import org.geotools.data.wfs.internal.WFSClient;
import org.geotools.data.wfs.internal.WFSConfig;
import org.geotools.data.wfs.internal.WFSGetCapabilities;
import org.geotools.data.wfs.internal.parsers.PullParserFeatureReader;
import org.geotools.data.wfs.internal.v2_0.StrictWFS_2_0_Strategy;
import org.geotools.http.HTTPClient;
import org.geotools.ows.ServiceException;
import org.geotools.xsd.PullParser;
import org.geotools.xsd.impl.ParserHandler;
import org.xml.sax.ext.EntityResolver2;

/**
 * {@link WFSClient} that lets a WFS 2.0.0 server sort, when the capabilities have the {@code ImplementsSorting}
 * constraint. GeoTools 35.2 only lets a WFS 1.1.0 server sort.
 *
 * <p>When the client can't sort, {@code ContentFeatureSource} sorts each page of features in memory after getting it
 * from the server with {@code STARTINDEX} and {@code COUNT}. Each page is sorted on its own, which gives a wrong order
 * across pages, and it fails when a feature has an attribute that isn't {@code Serializable}, such as an
 * {@code Instant} for a date. That also happens without a sort order, because {@code ContentFeatureSource} adds
 * {@code NATURAL_ORDER} when paging.
 *
 * <p>For WFS 2.0.0 the {@link StrictWFS_2_0_Strategy} GeoTools picks is replaced with {@link SortingWFS_2_0_Strategy},
 * which sends the sort order to the server. The client then always says it can sort, so GeoTools never sorts in memory:
 * in memory sorting is wrong with paging, and paging is always used for the attribute list. Instead:
 *
 * <ul>
 *   <li>Natural order (also the one {@code ContentFeatureSource} adds when paging) is not sent, so the server uses its
 *       own order. WFS 2.0 (ISO 19142) 7.9.2.5.4.4 requires that order to be the same across executions of the same
 *       query, so it is stable across pages.
 *   <li>Sorting on an attribute when the capabilities don't have the {@code ImplementsSorting} constraint is an error,
 *       see {@link SortingWFS_2_0_Strategy}.
 * </ul>
 *
 * <p>Other strategies, such as {@code ArcGisStrategy_2_0}, are left to GeoTools: no sorting on the server, and each
 * page sorted in memory.
 *
 * <p>This can be removed when GeoTools supports sorting for WFS 2.0.0 itself.
 *
 * <p>For a WFS that requires authentication, the parser of a WFS 2.0.0 GetFeature response gets a
 * {@link ServiceOriginEntityResolver}, so the schema in the response is fetched with the credentials, see
 * {@link #issueRequest(GetFeatureRequest)}.
 */
public class SortingWFSClient extends WFSClient {
  private final boolean canSort;

  public SortingWFSClient(URL capabilitiesURL, HTTPClient httpClient, WFSConfig config)
      throws IOException, ServiceException {
    super(capabilitiesURL, httpClient, config);

    // The strategy is chosen in a private method in the WFSClient constructor, so replace it afterwards. Only
    // replace the exact class, not subclasses such as ArcGisStrategy_2_0.
    if (getStrategy().getClass() == StrictWFS_2_0_Strategy.class) {
      SortingWFS_2_0_Strategy strategy = new SortingWFS_2_0_Strategy();
      strategy.setConfig(config);
      strategy.setCapabilities(getCapabilities());
      strategy.setImplementsSorting(implementsSorting(getCapabilities()));
      super.specification = strategy;
      canSort = true;
    } else {
      canSort = super.canSort();
    }
  }

  /**
   * Check whether WFS 2.0.0 capabilities have the {@code ImplementsSorting} conformance constraint set to
   * {@code TRUE}. This is a constraint in {@code fes:Filter_Capabilities/fes:Conformance}, not in
   * {@code ows:OperationsMetadata}.
   *
   * @param capabilities the capabilities
   * @return whether the server implements sorting
   */
  static boolean implementsSorting(WFSGetCapabilities capabilities) {
    if (!(capabilities.getParsedCapabilities() instanceof WFSCapabilitiesType caps)) {
      return false;
    }
    FilterCapabilitiesType filterCapabilities = caps.getFilterCapabilities();
    if (filterCapabilities == null || filterCapabilities.getConformance() == null) {
      return false;
    }
    for (DomainType constraint : filterCapabilities.getConformance().getConstraint()) {
      if ("ImplementsSorting".equals(constraint.getName())) {
        return constraint.getDefaultValue() != null
            && constraint.getDefaultValue().getValue() != null
            && "TRUE"
                .equals(constraint
                    .getDefaultValue()
                    .getValue()
                    .trim()
                    .toUpperCase(Locale.ROOT));
      }
    }
    return false;
  }

  @Override
  public boolean canSort() {
    return canSort;
  }

  /**
   * Issue a GetFeature request. When the WFS requires authentication and the response is parsed with a
   * {@link PullParserFeatureReader} (WFS 2.0.0), its parser gets a {@link ServiceOriginEntityResolver} in place of
   * the global entity resolver, so the schema of the features is fetched with the credentials.
   *
   * <p>The parser and its handler are private in GeoTools, so they are reached with reflection. This fails loudly
   * when GeoTools changes them, see {@code WFSFeatureSourceHelperTest}.
   */
  @Override
  public GetFeatureResponse issueRequest(GetFeatureRequest request) throws IOException {
    GetFeatureResponse response = super.issueRequest(request);
    if (config.getUser() != null && response.getFeatures() instanceof PullParserFeatureReader reader) {
      try {
        ParserHandler handler = getParserHandler(reader);
        handler.setEntityResolver(new ServiceOriginEntityResolver(
            request.getFinalURL().toURI(), (EntityResolver2) handler.getEntityResolver()));
      } catch (URISyntaxException e) {
        response.dispose();
        throw new IOException(e);
      }
    }
    return response;
  }

  static ParserHandler getParserHandler(PullParserFeatureReader reader) {
    try {
      Field parserField = PullParserFeatureReader.class.getDeclaredField("parser");
      parserField.setAccessible(true);
      PullParser parser = (PullParser) parserField.get(reader);
      Field handlerField = PullParser.class.getDeclaredField("handler");
      handlerField.setAccessible(true);
      return (ParserHandler) handlerField.get(parser);
    } catch (ReflectiveOperationException | ClassCastException e) {
      throw new IllegalStateException("Can't set the entity resolver of the GeoTools WFS GetFeature parser", e);
    }
  }
}
