/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence.helper;

import static ch.rasc.sse.eventbus.SseEvent.DEFAULT_EVENT;

import ch.rasc.sse.eventbus.SseEvent;
import ch.rasc.sse.eventbus.SseEventBus;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.geotools.api.data.ServiceInfo;
import org.geotools.data.ows.AbstractOpenWebService;
import org.geotools.data.ows.Capabilities;
import org.geotools.data.ows.OperationType;
import org.geotools.http.HTTPClient;
import org.geotools.http.HTTPClientFinder;
import org.geotools.http.HTTPResponse;
import org.geotools.ows.ServiceException;
import org.geotools.ows.wms.Layer;
import org.geotools.ows.wms.WMSCapabilities;
import org.geotools.ows.wms.WebMapServer;
import org.geotools.ows.wmts.WebMapTileServer;
import org.geotools.ows.wmts.model.WMTSLayer;
import org.geotools.xml.DocumentFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import org.tailormap.api.admin.model.CapabilitiesLoadingEvent;
import org.tailormap.api.admin.model.ServerSentEvent;
import org.tailormap.api.configuration.TailormapConfig;
import org.tailormap.api.geotools.ResponseTeeingHTTPClient;
import org.tailormap.api.geotools.WMSServiceExceptionUtil;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.persistence.json.GeoServiceLayer;
import org.tailormap.api.persistence.json.GeoServiceProtocol;
import org.tailormap.api.persistence.json.ServiceAuthentication;
import org.tailormap.api.persistence.json.TMServiceCapabilitiesRequest;
import org.tailormap.api.persistence.json.TMServiceCapabilitiesRequestGetFeatureInfo;
import org.tailormap.api.persistence.json.TMServiceCapabilitiesRequestGetMap;
import org.tailormap.api.persistence.json.TMServiceCaps;
import org.tailormap.api.persistence.json.TMServiceCapsCapabilities;
import org.tailormap.api.persistence.json.TMServiceInfo;
import org.tailormap.api.persistence.json.WMSStyle;
import org.tailormap.api.viewer.model.Service.ServerTypeEnum;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class GeoServiceHelper implements CapabilitiesLoadingProgressReporting {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());
  private final TailormapConfig tailormapConfig;
  private final SseEventBus eventBus;
  private final JsonMapper mapper;

  /**
   * The forms of an EPSG CRS that can be in an OGC API tileset: an OGC CRS URI
   * ({@code http://www.opengis.net/def/crs/EPSG/0/28992}), a URN ({@code urn:ogc:def:crs:EPSG::28992}, possibly with
   * a version) or a code ({@code EPSG:28992}).
   */
  private static final Pattern OGC_API_EPSG_CRS_PATTERN = Pattern.compile(
      "^(?:https?://www\\.opengis\\.net/def/crs/EPSG/[^/]+/|urn:ogc:def:crs:EPSG:[^:]*:|EPSG:)(\\d+)$",
      Pattern.CASE_INSENSITIVE);

  public GeoServiceHelper(TailormapConfig tailormapConfig, SseEventBus eventBus, JsonMapper mapper) {
    this.tailormapConfig = tailormapConfig;
    this.eventBus = eventBus;
    this.mapper = mapper;
  }

  public static ServerTypeEnum guessServerTypeFromUrl(String url) {

    if (StringUtils.isBlank(url)) {
      return org.tailormap.api.viewer.model.Service.ServerTypeEnum.GENERIC;
    }
    if (url.contains("/arcgis/")) {
      return org.tailormap.api.viewer.model.Service.ServerTypeEnum.GENERIC;
    }
    if (url.contains("/geoserver/")) {
      return org.tailormap.api.viewer.model.Service.ServerTypeEnum.GEOSERVER;
    }
    if (url.contains("/mapserv")) { // /cgi-bin/mapserv, /cgi-bin/mapserv.cgi, /cgi-bin/mapserv.fcgi
      return org.tailormap.api.viewer.model.Service.ServerTypeEnum.MAPSERVER;
    }
    return org.tailormap.api.viewer.model.Service.ServerTypeEnum.GENERIC;
  }

  public static String getWmsRequest(String uri) {
    return getWmsRequest(uri == null ? null : URI.create(uri));
  }

  /**
   * Extracts the value of the WMS &quot;REQUEST&quot; parameter (case-insensitive) from the given URI.
   *
   * @param uri the URI to extract the request parameter from
   * @return the value of the request parameter, or null if not found
   */
  public static String getWmsRequest(URI uri) {
    if (uri == null || uri.getQuery() == null) {
      return null;
    }
    return UriComponentsBuilder.fromUri(uri).build().getQueryParams().entrySet().stream()
        .filter(entry -> "request".equalsIgnoreCase(entry.getKey()))
        .map(entry -> entry.getValue().getFirst())
        .findFirst()
        .orElse(null);
  }

  public GeoService loadServiceCapabilities(GeoService geoService)
      throws IOException, IllegalArgumentException, URISyntaxException, ServiceException,
          UnsupportedOperationException {

    final Instant startedAt = Instant.now();
    final OffsetDateTime startedAtOffset =
        startedAt.atOffset(ZoneId.systemDefault().getRules().getOffset(startedAt));
    CapabilitiesLoadingEvent event = new CapabilitiesLoadingEvent()
        .startedAt(startedAtOffset)
        .title(StringUtils.isNotBlank(geoService.getTitle()) ? geoService.getTitle() : geoService.getUrl())
        .id(geoService.getId() != null ? geoService.getId() : null);

    if (geoService.getProtocol() == GeoServiceProtocol.XYZ) {
      setXyzCapabilities(geoService);
      return geoService;
    }

    if (geoService.getProtocol() == GeoServiceProtocol.TILES3D) {
      set3DTilesCapabilities(geoService);
      return geoService;
    }

    if (geoService.getProtocol() == GeoServiceProtocol.QUANTIZEDMESH) {
      setQuantizedMeshCapabilities(geoService);
      return geoService;
    }

    if (geoService.getProtocol() == GeoServiceProtocol.OGCAPITILES) {
      // Before the client below is created, because that one sends the login details of the service
      loadOgcApiTilesCapabilities(geoService, event, startedAt);
      return geoService;
    }

    ResponseTeeingHTTPClient client = new ResponseTeeingHTTPClient(
        HTTPClientFinder.createClient(), null, Set.of("Access-Control-Allow-Origin"));

    ServiceAuthentication auth = geoService.getAuthentication();
    if (auth != null && auth.getMethod() == ServiceAuthentication.MethodEnum.PASSWORD) {
      client.setUser(auth.getUsername());
      client.setPassword(auth.getPassword());
    }

    setTimeoutsAndGzip(client);

    logger.info(
        "Get capabilities for {} {} from URL {}",
        geoService.getProtocol(),
        geoService.getId() == null ? "(new)" : "id " + geoService.getId(),
        geoService.getUrl());

    reportCapabilitiesLoadingProgress(event.message("Getting capabilities for " + event.getTitle()));
    // TODO: micrometer met tags voor URL/id van service

    switch (geoService.getProtocol()) {
      case WMS -> loadWMSCapabilities(geoService, client, event);
      case WMTS -> loadWMTSCapabilities(geoService, client, event);
      default ->
        throw new UnsupportedOperationException(
            "Unsupported geo service protocol: " + geoService.getProtocol());
    }

    if (geoService.getTitle() == null) {
      geoService.setTitle(Optional.ofNullable(geoService.getServiceCapabilities())
          .map(TMServiceCaps::getServiceInfo)
          .map(TMServiceInfo::getTitle)
          .orElse(null));
    }

    if (logger.isDebugEnabled()) {
      logger.debug("Loaded service layers: {}", geoService.getLayers());
    } else {
      logger.info(
          "Loaded service layers: {}",
          geoService.getLayers().stream()
              .filter(Predicate.not(GeoServiceLayer::getVirtual))
              .map(GeoServiceLayer::getName)
              .collect(Collectors.toList()));
    }
    this.reportCapabilitiesLoadingProgress(event.message("Finished loading geoservice capabilities in "
            + (Instant.now().toEpochMilli() - startedAt.toEpochMilli()) + " ms")
        // total is not set for WMS/WMTS capabilities loading,
        // so we just set it to progress (or 1) to indicate that we are done
        .progress(event.getProgress() == null ? 1 : event.getProgress()));
    return geoService;
  }

  private static void setXyzCapabilities(GeoService geoService) {
    geoService.setLayers(List.of(new GeoServiceLayer()
        .id("0")
        .root(true)
        .name("xyz")
        .title(geoService.getTitle())
        .crs(Set.of(geoService.getSettings().getXyzCrs()))
        .virtual(false)
        .queryable(false)));
  }

  private void setTimeoutsAndGzip(HTTPClient client) {
    // tailormap-api.timeout is in milliseconds, the GeoTools HTTPClient timeouts are in seconds
    int timeoutSeconds = Math.max(1, Math.round(this.tailormapConfig.getTimeout() / 1000f));
    client.setReadTimeout(timeoutSeconds);
    client.setConnectTimeout(timeoutSeconds);
    client.setTryGzip(true);
  }

  /**
   * Load the CRS of an OGC API - Tiles tileset and set a single layer with that CRS. The service URL is the URL of a
   * tileset. Only the {@code crs} property is read, nothing else is stored. The service login details are not sent,
   * because the viewer loads the tileset and tiles directly from the service.
   */
  private void loadOgcApiTilesCapabilities(GeoService geoService, CapabilitiesLoadingEvent event, Instant startedAt)
      throws IOException, URISyntaxException {

    logger.info(
        "Get OGC API - Tiles tileset for {} from URL {}",
        geoService.getId() == null ? "(new)" : "id " + geoService.getId(),
        geoService.getUrl());
    reportCapabilitiesLoadingProgress(event.message("Getting OGC API - Tiles tileset for " + event.getTitle()));

    HTTPClient client = HTTPClientFinder.createClient();
    setTimeoutsAndGzip(client);

    JsonNode tileset;
    HTTPResponse response = null;
    try {
      response = client.get(
          new URI(geoService.getUrl()).toURL(), Map.of("Accept", MediaType.APPLICATION_JSON_VALUE));
      try (InputStream in = response.getResponseStream()) {
        tileset = mapper.readTree(in);
      }
    } catch (JacksonException e) {
      throw new IOException("Not an OGC API - Tiles tileset: the response is not JSON", e);
    } catch (IOException e) {
      throw new IOException("Error loading OGC API - Tiles tileset: " + e, e);
    } finally {
      if (response != null) {
        response.dispose();
      }
    }

    if (tileset == null || !tileset.isObject()) {
      throw new IOException("Not an OGC API - Tiles tileset: the response is not a JSON object");
    }

    if (tileset.path("tilesets").isArray()) {
      throw new IOException(getOgcApiTilesetListMessage(tileset.get("tilesets")));
    }

    String crs = getOgcApiTilesetCrs(tileset.get("crs"));
    if (crs == null) {
      throw new IOException("Not an OGC API - Tiles tileset: no crs property with a URI");
    }
    String epsgCode = toEpsgCode(crs);
    if (epsgCode == null) {
      throw new IOException("Unsupported CRS in OGC API - Tiles tileset, only EPSG CRSes are supported: " + crs);
    }

    geoService.setLayers(List.of(new GeoServiceLayer()
        .id("0")
        .root(true)
        .name("ogcapitiles")
        .title(StringUtils.isNotBlank(geoService.getTitle()) ? geoService.getTitle() : geoService.getUrl())
        .crs(Set.of(epsgCode))
        .virtual(false)
        .queryable(false)));

    logger.info("Loaded OGC API - Tiles tileset with CRS {} ({})", epsgCode, crs);
    reportCapabilitiesLoadingProgress(event.message("Finished loading OGC API - Tiles tileset in "
            + (Instant.now().toEpochMilli() - startedAt.toEpochMilli()) + " ms")
        .progress(1));
  }

  /**
   * Get the CRS URI from the {@code crs} property of a tileset, which is a URI string or an object with a {@code uri}
   * (or a {@code wkt}, which is not supported).
   */
  private static String getOgcApiTilesetCrs(JsonNode crsNode) {
    if (crsNode == null) {
      return null;
    }
    if (crsNode.isString()) {
      return crsNode.stringValue();
    }
    if (crsNode.isObject() && crsNode.path("uri").isString()) {
      return crsNode.get("uri").stringValue();
    }
    return null;
  }

  /**
   * Get the error message for a tileset list ({@code {datasetAPI}/tiles} or {@code {datasetAPI}/map/tiles}) instead
   * of a tileset, with the URLs of the tilesets in the list.
   */
  private static String getOgcApiTilesetListMessage(JsonNode tilesets) {
    List<String> urls = new ArrayList<>();
    for (JsonNode tilesetLink : tilesets) {
      for (JsonNode link : tilesetLink.path("links")) {
        if (link.path("rel").isString()
            && "self".equals(link.get("rel").stringValue())
            && link.path("href").isString()) {
          urls.add(link.get("href").stringValue());
        }
      }
    }
    String message = "Not an OGC API - Tiles tileset but a list of tilesets";
    return urls.isEmpty()
        ? message
        : message + ", use the URL of one of these tilesets: " + String.join(", ", urls);
  }

  /**
   * Convert an EPSG CRS from an OGC API (a URI such as {@code http://www.opengis.net/def/crs/EPSG/0/28992}, a URN
   * such as {@code urn:ogc:def:crs:EPSG::28992} or a code such as {@code EPSG:28992}) to an {@code EPSG:xxxx} code.
   * The GeoServer Web Mercator gridset code {@code EPSG:900913} becomes {@code EPSG:3857}.
   *
   * @param crs the CRS from the OGC API
   * @return the EPSG code, or null if the CRS is not an EPSG CRS in a supported form
   */
  public static String toEpsgCode(String crs) {
    if (crs == null) {
      return null;
    }
    Matcher matcher = OGC_API_EPSG_CRS_PATTERN.matcher(crs.trim());
    if (!matcher.matches()) {
      return null;
    }
    String code = matcher.group(1);
    if ("900913".equals(code)) {
      code = "3857";
    }
    return "EPSG:" + code;
  }

  private static void set3DTilesCapabilities(GeoService geoService) {
    geoService.setLayers(List.of(new GeoServiceLayer()
        .id("0")
        .root(true)
        .name("tiles3d")
        .title(geoService.getTitle())
        .virtual(false)
        .queryable(false)));
  }

  private static void setQuantizedMeshCapabilities(GeoService geoService) {
    geoService.setLayers(List.of(new GeoServiceLayer()
        .id("0")
        .root(true)
        .name("quantizedmesh")
        .title(geoService.getTitle())
        .virtual(false)
        .queryable(false)));
  }

  private void setServiceInfo(
      GeoService geoService,
      ResponseTeeingHTTPClient client,
      AbstractOpenWebService<? extends Capabilities, Layer> ows) {
    geoService.setCapabilities(client.getLatestResponseCopy());
    geoService.setCapabilitiesContentType(MediaType.APPLICATION_XML_VALUE);
    geoService.setCapabilitiesFetched(Instant.now());

    ServiceInfo info = ows.getInfo();

    TMServiceCaps caps = new TMServiceCaps();
    geoService.setServiceCapabilities(caps);

    caps.setCorsAllowOrigin(client.getLatestResponse().getResponseHeader("Access-Control-Allow-Origin"));

    if (info != null) {
      if (StringUtils.isBlank(geoService.getTitle())) {
        geoService.setTitle(info.getTitle());
      }

      caps.serviceInfo(new TMServiceInfo()
          .keywords(info.getKeywords())
          .description(info.getDescription())
          .title(info.getTitle())
          .publisher(info.getPublisher())
          .schema(info.getSchema())
          .source(info.getSource()));

      geoService.setAdvertisedUrl(info.getSource().toString());
    } else if (ows.getCapabilities() != null && ows.getCapabilities().getService() != null) {
      org.geotools.data.ows.Service service = ows.getCapabilities().getService();

      if (StringUtils.isBlank(geoService.getTitle())) {
        geoService.setTitle(service.getTitle());
      }
      caps.setServiceInfo(new TMServiceInfo().keywords(Set.copyOf(List.of(service.getKeywordList()))));
    }
  }

  private GeoServiceLayer toGeoServiceLayer(Layer l, List<? extends Layer> layers) {
    return new GeoServiceLayer()
        .id(String.valueOf(layers.indexOf(l)))
        .name(l.getName())
        .root(l.getParent() == null)
        .title(l.getTitle())
        .maxScale(Double.isNaN(l.getScaleDenominatorMax()) ? null : l.getScaleDenominatorMax())
        .minScale(Double.isNaN(l.getScaleDenominatorMin()) ? null : l.getScaleDenominatorMin())
        .virtual(l.getName() == null)
        .crs(l.getSrs())
        .latLonBoundingBox(GeoToolsHelper.boundsFromCRSEnvelope(l.getLatLonBoundingBox()))
        .styles(l.getStyles().stream()
            .map(gtStyle -> {
              WMSStyle style = new WMSStyle()
                  .name(gtStyle.getName())
                  .title(Optional.ofNullable(gtStyle.getTitle())
                      .map(Objects::toString)
                      .orElse(null))
                  .abstractText(Optional.ofNullable(gtStyle.getAbstract())
                      .map(Objects::toString)
                      .orElse(null));
              try {
                List<?> legendUrls = gtStyle.getLegendURLs();
                // GeoTools will replace invalid URLs with null in legendURLs
                if (legendUrls != null && !legendUrls.isEmpty() && legendUrls.getFirst() != null) {
                  style.legendUrl(new URI((String) legendUrls.getFirst()));
                }
              } catch (URISyntaxException ignored) {
                // Won't occur because GeoTools would have already returned null on
                // invalid URL
              }
              return style;
            })
            .collect(Collectors.toList()))
        .queryable(l.isQueryable())
        .abstractText(l.get_abstract())
        .keywords(l.getKeywords() == null ? Set.of() : Set.copyOf(List.of(l.getKeywords())))
        .children(l.getLayerChildren().stream()
            .map(layers::indexOf)
            .map(String::valueOf)
            .collect(Collectors.toList()));
  }

  private void addLayerRecursive(
      GeoService geoService, List<? extends Layer> layers, Layer layer, Set<String> parentCrs) {
    GeoServiceLayer geoServiceLayer = toGeoServiceLayer(layer, layers);
    // Crses are inherited from the parent and this is applied by GeoTools so Layer.getSrs() has all
    // supported crses, but to save space we reverse that by only saving new crses for child layers
    // -- just like the original WMS capabilities.
    geoServiceLayer.getCrs().removeAll(parentCrs);
    geoService.getLayers().add(geoServiceLayer);
    for (Layer l : layer.getLayerChildren()) {
      addLayerRecursive(geoService, layers, l, layer.getSrs());
    }
  }

  private void loadWMSCapabilities(
      GeoService geoService, ResponseTeeingHTTPClient client, CapabilitiesLoadingEvent event)
      throws IOException, IllegalArgumentException, URISyntaxException, ServiceException,
          UnsupportedOperationException {
    WebMapServer wms;
    try {
      reportCapabilitiesLoadingProgress(
          event.message("Loading WMS capabilities").progress(0));
      wms = new WebMapServer(
          new URI(geoService.getUrl()).toURL(),
          client,
          Map.of(
              // allow DTD for WMS 1.1.x
              DocumentFactory.ENABLE_DTD, true));
    } catch (ClassCastException | IllegalStateException e) {
      // The gt-wms module tries to cast the XML unmarshalling result expecting capabilities, but a
      // WMS 1.0.0/1.1.0 ServiceException may have been unmarshalled which leads to a
      // ClassCastException.

      // A WMS 1.3.0 ServiceExceptionReport leads to an IllegalStateException because of a call to
      // Throwable.initCause() on a SAXException that already has a cause.
      // In these cases, try to extract a message from the HTTP response
      String contentType = client.getLatestResponse().getContentType();
      if (contentType != null && contentType.contains("text/xml")) {
        String wmsException =
            WMSServiceExceptionUtil.tryGetServiceExceptionMessage(client.getLatestResponseCopy());
        throw new IOException("Error loading WMS capabilities: "
            + (wmsException != null
                ? wmsException
                : new String(client.getLatestResponseCopy(), StandardCharsets.UTF_8)));
      } else {
        throw e;
      }
    } catch (IOException e) {
      // This tries to match a HttpURLConnection (which the default GeoTools SimpleHTTPClient uses)
      // exception message. In a container environment the JVM is always in English so never
      // localized.
      if (e.getMessage().contains("Server returned HTTP response code: 401 for URL:")) {
        throw new IOException(
            "Error loading WMS, got 401 unauthorized response (credentials may be required or invalid)");
      } else {
        throw e;
      }
    }

    OperationType getMap = wms.getCapabilities().getRequest().getGetMap();
    OperationType getFeatureInfo = wms.getCapabilities().getRequest().getGetFeatureInfo();

    if (getMap == null) {
      throw new UnsupportedOperationException("Service does not support GetMap");
    }

    setServiceInfo(geoService, client, wms);

    WMSCapabilities wmsCapabilities = wms.getCapabilities();

    // TODO Jackson annotations op GeoTools classes of iets anders slims?

    geoService
        .getServiceCapabilities()
        .capabilities(new TMServiceCapsCapabilities()
            .version(wmsCapabilities.getVersion())
            .updateSequence(wmsCapabilities.getUpdateSequence())
            .abstractText(wmsCapabilities.getService().get_abstract())
            .request(new TMServiceCapabilitiesRequest()
                .getMap(new TMServiceCapabilitiesRequestGetMap()
                    .formats(Set.copyOf(getMap.getFormats())))
                .getFeatureInfo(
                    getFeatureInfo == null
                        ? null
                        : new TMServiceCapabilitiesRequestGetFeatureInfo()
                            .formats(Set.copyOf(getFeatureInfo.getFormats())))
                .describeLayer(
                    wms.getCapabilities().getRequest().getDescribeLayer() != null)));

    if (logger.isDebugEnabled()) {
      logger.debug("Loaded capabilities, service capabilities: {}", geoService.getServiceCapabilities());
    } else {
      logger.info(
          "Loaded capabilities from \"{}\", title: \"{}\"",
          geoService.getUrl(),
          geoService.getServiceCapabilities() != null
                  && geoService.getServiceCapabilities().getServiceInfo() != null
              ? geoService
                  .getServiceCapabilities()
                  .getServiceInfo()
                  .getTitle()
              : "(none)");
    }
    reportCapabilitiesLoadingProgress(
        event.message("Loaded WMS capabilities").progress(1));
    geoService.setLayers(new ArrayList<>());
    addLayerRecursive(
        geoService,
        wms.getCapabilities().getLayerList(),
        wms.getCapabilities().getLayer(),
        Set.of());
  }

  private void loadWMTSCapabilities(
      GeoService geoService, ResponseTeeingHTTPClient client, CapabilitiesLoadingEvent event)
      throws ServiceException, URISyntaxException, IOException {
    reportCapabilitiesLoadingProgress(
        event.message("Loading WMTS capabilities").progress(0));
    WebMapTileServer wmts = new WebMapTileServer(new URI(geoService.getUrl()).toURL(), client);
    setServiceInfo(geoService, client, wmts);

    // TODO set capabilities if we need something from it

    List<WMTSLayer> layers = wmts.getCapabilities().getLayerList();
    geoService.setLayers(
        layers.stream().map(l -> toGeoServiceLayer(l, layers)).collect(Collectors.toList()));
  }

  /**
   * Try to extract the legend url from the styles of the layer. This works by getting all styles for the layer and
   * then removing any styles attached to other (parent) layers from the list of all styles. What remains is/are the
   * legend url(s) for the layer. <i>NOTE: when a layer has more than one -not an inherited style- style the first
   * style is used.</i>
   *
   * @param service the service that has the layer
   * @param serviceLayer the layer to get the legend url for
   * @return a URI to the legend image or null if not found
   */
  public static URI getLayerLegendUrlFromStyles(GeoService service, GeoServiceLayer serviceLayer) {
    if (serviceLayer.getRoot()) {
      // if this is a root layer, there are no parent layers, return the first style we find for
      // this layer, if any
      return serviceLayer.getStyles().stream()
          .findFirst()
          .map(WMSStyle::getLegendUrl)
          .orElse(null);
    }

    // Work on a copy: the styles list belongs to the (persistent) GeoService entity and must not be modified
    final List<WMSStyle> allOurLayersStyles = new ArrayList<>(serviceLayer.getStyles());
    if (allOurLayersStyles.size() == 1) {
      return allOurLayersStyles.getFirst().getLegendUrl();
    }
    // remove the styles from all the other layer(s) from the list of all our layers styles
    service.getLayers().stream()
        .filter(layer -> !layer.equals(serviceLayer))
        .forEach(layer -> allOurLayersStyles.removeAll(layer.getStyles()));

    return allOurLayersStyles.stream()
        .findFirst()
        .map(WMSStyle::getLegendUrl)
        .orElse(null);
  }

  @Override
  public void reportCapabilitiesLoadingProgress(CapabilitiesLoadingEvent event) {
    ServerSentEvent serverSentEvent = new ServerSentEvent()
        .eventType(ServerSentEvent.EventTypeEnum.CAPABILITIES_LOADING)
        .details(event);
    try {
      if (this.eventBus.countSubscribers(DEFAULT_EVENT) == 0) {
        return;
      }
      this.eventBus.handleEvent(SseEvent.of(DEFAULT_EVENT, mapper.writeValueAsString(serverSentEvent)));
    } catch (JacksonException e) {
      logger.error("Error publishing geoservice capabilities loading progress event", e);
    }
  }
}
