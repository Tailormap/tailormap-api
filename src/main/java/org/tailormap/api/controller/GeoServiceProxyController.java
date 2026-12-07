/*
 * Copyright (C) 2022 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.springframework.http.HttpHeaders.ACCEPT;
import static org.springframework.http.HttpHeaders.CACHE_CONTROL;
import static org.springframework.http.HttpHeaders.CONTENT_DISPOSITION;
import static org.springframework.http.HttpHeaders.CONTENT_LENGTH;
import static org.springframework.http.HttpHeaders.CONTENT_RANGE;
import static org.springframework.http.HttpHeaders.CONTENT_TYPE;
import static org.springframework.http.HttpHeaders.ETAG;
import static org.springframework.http.HttpHeaders.EXPIRES;
import static org.springframework.http.HttpHeaders.IF_MATCH;
import static org.springframework.http.HttpHeaders.IF_MODIFIED_SINCE;
import static org.springframework.http.HttpHeaders.IF_NONE_MATCH;
import static org.springframework.http.HttpHeaders.IF_RANGE;
import static org.springframework.http.HttpHeaders.IF_UNMODIFIED_SINCE;
import static org.springframework.http.HttpHeaders.LAST_MODIFIED;
import static org.springframework.http.HttpHeaders.PRAGMA;
import static org.springframework.http.HttpHeaders.RANGE;
import static org.springframework.http.HttpHeaders.REFERER;
import static org.springframework.http.HttpHeaders.USER_AGENT;
import static org.springframework.web.bind.annotation.RequestMethod.GET;
import static org.springframework.web.bind.annotation.RequestMethod.POST;
import static org.tailormap.api.persistence.helper.GeoServiceHelper.getWmsRequest;
import static org.tailormap.api.util.HttpProxyUtil.addForwardedForRequestHeaders;
import static org.tailormap.api.util.HttpProxyUtil.configureProxyRequestBuilderForUri;
import static org.tailormap.api.util.HttpProxyUtil.passthroughRequestHeaders;
import static org.tailormap.api.util.HttpProxyUtil.passthroughResponseHeaders;
import static org.tailormap.api.util.HttpProxyUtil.setHttpBasicAuthenticationHeader;

import io.micrometer.core.annotation.Timed;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.AbstractMap;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.apache.hc.core5.http.HeaderElement;
import org.apache.hc.core5.http.message.BasicHeaderValueParser;
import org.apache.hc.core5.http.message.ParserCursor;
import org.geotools.filter.text.cql2.CQLException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import org.tailormap.api.annotation.AppRestController;
import org.tailormap.api.geotools.FilterUtil;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.persistence.helper.GeoServiceHelper;
import org.tailormap.api.persistence.json.AppLayerSettings;
import org.tailormap.api.persistence.json.AppTreeLayerNode;
import org.tailormap.api.persistence.json.GeoServiceLayer;
import org.tailormap.api.persistence.json.GeoServiceLayerSettings;
import org.tailormap.api.persistence.json.GeoServiceProtocol;
import org.tailormap.api.persistence.json.ServiceAuthentication;
import org.tailormap.api.repository.FeatureSourceRepository;
import org.tailormap.api.security.AuthorisationService;
import org.tailormap.api.viewer.model.Service.ServerTypeEnum;

/**
 * Proxy controller for OGC WMS, WMTS, and 3D Tiles services. Does not attempt to hide the original service URL. Mostly
 * useful for access to HTTP Basic secured services without sending the credentials to the client. The access control is
 * handled by Spring Security and the authorizations configured on the service.
 *
 * <p>Only supports GET requests. Does not support CORS, only meant for tailormap-viewer from the same origin.
 *
 * <p>Implementation note: uses the Java 11 HttpClient. Spring cloud gateway can proxy with many more features but
 * cannot be used in a non-reactive application.
 */
@AppRestController
@Validated
// Can't use ${tailormap-api.base-path} because linkTo() won't work
@RequestMapping(path = "/api/{viewerKind}/{viewerName}/layer/{appLayerId}/proxy")
public class GeoServiceProxyController {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());
  private final AuthorisationService authorisationService;
  private final FeatureSourceRepository featureSourceRepository;
  private final TransactionTemplate transactionTemplate;
  private final HttpClient httpClient;
  private final Duration requestTimeout;

  private static final String CROSS_ORIGIN_RESOURCE_POLICY = "Cross-Origin-Resource-Policy";
  private static final String CONTENT_SECURITY_POLICY = "Content-Security-Policy";

  private static final Set<String> REMOVED_CACHE_CONTROL_DIRECTIVES = Set.of("public", "private", "s-maxage");

  public static final String TILES3D_DESCRIPTION_PATH = "tiles3dDescription";

  @Value("${tailormap-api.proxy.passthrough.layerpatterns:}")
  private Set<String> proxyLayerPassthroughPatterns = Set.of();

  @Value("${tailormap-api.proxy.passthrough.hostnames:}")
  private Set<String> proxyPassthroughHostNames = Set.of();

  /** Parameters (case-insensitive) which name the layer(s) to request from a WMS or WMTS. */
  private static final List<String> LAYER_PARAMS = List.of("LAYERS", "QUERY_LAYERS", "LAYER");

  /**
   * Parameters (case-insensitive) which are not allowed. An SLD (or a GeoServer style in another format) can name any
   * layer of a WMS, and an OGC filter can use functions which query other layers (such as GeoServer's querySingle()).
   * These would bypass the layer name checks, and the proxied service checks the access rights of the credentials of
   * the service, not those of the Tailormap user. The viewer doesn't use these parameters.
   */
  private static final List<String> FORBIDDEN_PARAMS =
      List.of("SLD", "SLD_BODY", "SLD_URL", "STYLE_BODY", "STYLE_URL", "FILTER");

  /** Allowed WMS operations (lowercase) and the layer parameters each requires. */
  private static final Map<String, Set<String>> WMS_REQUEST_LAYER_PARAMS = Map.of(
      "getcapabilities", Set.of(),
      "getmap", Set.of("LAYERS"),
      "getfeatureinfo", Set.of("LAYERS", "QUERY_LAYERS"),
      "getlegendgraphic", Set.of("LAYER"));

  /** Allowed WMTS (KVP) operations (lowercase) and the layer parameters each requires. */
  private static final Map<String, Set<String>> WMTS_REQUEST_LAYER_PARAMS = Map.of(
      "getcapabilities", Set.of(),
      "gettile", Set.of("LAYER"),
      "getfeatureinfo", Set.of("LAYER"));

  /** Parameters a request to the legend proxy may not set, so the legend is always for the app layer. */
  private static final List<String> LEGEND_FORBIDDEN_PARAMS =
      List.of("LAYER", "LAYERS", "QUERY_LAYERS", "SLD", "SLD_BODY", "SLD_URL");

  /**
   * Parameters (uppercase) from a request to the legend proxy which are copied to the legend URL: the parameters the
   * viewer adds to enhance the legend image. Other parameters are ignored, so a request can't change parameters of
   * the legend URL such as MapServer's MAP parameter to access other layers with the credentials of the service.
   */
  private static final Set<String> LEGEND_ALLOWED_PARAMS =
      Set.of("STYLE", "SCALE", "LANGUAGE", "LEGEND_OPTIONS", "MAP_RESOLUTION");

  public GeoServiceProxyController(
      AuthorisationService authorisationService,
      FeatureSourceRepository featureSourceRepository,
      PlatformTransactionManager transactionManager,
      @Value("${tailormap-api.proxy.connect-timeout:10s}") Duration connectTimeout,
      @Value("${tailormap-api.proxy.request-timeout:60s}") Duration requestTimeout) {
    this.authorisationService = authorisationService;
    this.featureSourceRepository = featureSourceRepository;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
    this.transactionTemplate.setReadOnly(true);
    this.requestTimeout = requestTimeout;

    final HttpClient.Builder builder = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(connectTimeout);
    this.httpClient = builder.build();
  }

  @RequestMapping(
      method = {GET, POST},
      path = "/tiles3d/**")
  public ResponseEntity<?> proxy3dtiles(
      @ModelAttribute Application application,
      @ModelAttribute AppTreeLayerNode appTreeLayerNode,
      @ModelAttribute GeoService service,
      @ModelAttribute GeoServiceLayer layer,
      HttpServletRequest request) {

    checkRequestValidity(application, appTreeLayerNode, service, layer, GeoServiceProtocol.TILES3D, request);

    final URI uri;
    try {
      uri = build3DTilesUrl(service, request);
    } catch (IllegalArgumentException e) {
      throw invalidServiceUrl(service, layer, e);
    }
    return doProxy(uri, service, request);
  }

  @RequestMapping(
      method = {GET, POST},
      path = "/{protocol}")
  @Timed(value = "proxy", description = "Proxy OGC service calls")
  public ResponseEntity<?> proxy(
      @ModelAttribute Application application,
      @ModelAttribute AppTreeLayerNode appTreeLayerNode,
      @ModelAttribute GeoService service,
      @ModelAttribute GeoServiceLayer layer,
      @PathVariable("protocol") GeoServiceProtocol protocol,
      HttpServletRequest request) {

    checkRequestValidity(application, appTreeLayerNode, service, layer, protocol, request);

    return switch (protocol) {
      case WMS, WMTS -> {
        final URI uri;
        try {
          uri = buildWMSUrl(service, request);
        } catch (IllegalArgumentException e) {
          throw invalidServiceUrl(service, layer, e);
        }
        yield doProxy(uri, service, request);
      }
      case LEGEND -> {
        final URI legendURI;
        try {
          legendURI = buildLegendURI(service, layer, request);
        } catch (IllegalArgumentException e) {
          throw invalidServiceUrl(service, layer, e);
        }
        if (legendURI == null) {
          logger.debug("No legend URL found for layer {} of service {}", layer.getName(), service.getId());
          throw new ResponseStatusException(
              HttpStatus.NOT_FOUND, "No legend URL for layer \"%s\"".formatted(layer.getName()));
        }
        yield doProxy(legendURI, service, request);
      }
      case TILES3D ->
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Incorrect 3D Tiles proxy request: No path to capabilities or content");
      default ->
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported proxy protocol: " + protocol);
    };
  }

  private void checkRequestValidity(
      Application application,
      AppTreeLayerNode appTreeLayerNode,
      GeoService service,
      GeoServiceLayer layer,
      GeoServiceProtocol protocol,
      HttpServletRequest request) {
    if (service == null || layer == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    if (GeoServiceProtocol.XYZ.equals(protocol)) {
      throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "XYZ proxying not implemented");
    }

    // Check the protocol of the service and not the protocol from the request path, so legend requests are refused
    // too
    if (service.getProtocol() == GeoServiceProtocol.OGCAPITILES) {
      throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "OGC API - Tiles proxying not implemented");
    }

    if (!(service.getProtocol().equals(protocol) || GeoServiceProtocol.LEGEND.equals(protocol))) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid proxy protocol: " + protocol);
    }

    if (!service.getSettings().getUseProxy()) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Proxy not enabled for requested service");
    }

    if (GeoServiceProtocol.WMS.equals(protocol) || GeoServiceProtocol.WMTS.equals(protocol)) {
      checkOgcRequestParams(service, layer, protocol, request.getParameterMap());
    } else if (GeoServiceProtocol.LEGEND.equals(protocol)) {
      checkLegendRequestParams(request.getParameterMap());
    }

    if (authorisationService.mustDenyAccessForSecuredProxy(service)) {
      logger.debug(
          "Denying proxy for layer \"{}\" in app #{} (\"{}\") from secured service #{} (URL {}): user is not authenticated",
          layer.getName(),
          application.getId(),
          application.getName(),
          service.getId(),
          service.getUrl());
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    if (GeoServiceProtocol.WMS.equals(protocol) || GeoServiceProtocol.WMTS.equals(protocol)) {
      findFeatureTypeAndCheckRequestParams(
          application, appTreeLayerNode, service, layer, request.getParameterMap());
    }
  }

  /**
   * Looks up the feature type of the app layer for {@link #checkFeatureTypeRequestParams(TMFeatureType,
   * AppLayerSettings, Map)}, only for requests that need it so not for every map image or tile. The lookup uses a
   * short transaction, which is finished before proxying so no database connection is held while waiting for the
   * proxied service (HTM-2418).
   */
  private void findFeatureTypeAndCheckRequestParams(
      Application application,
      AppTreeLayerNode appTreeLayerNode,
      GeoService service,
      GeoServiceLayer layer,
      Map<String, String[]> params) {
    if (!"getfeatureinfo".equalsIgnoreCase(getSingleParam(params, "REQUEST")) && !hasParam(params, "CQL_FILTER")) {
      return;
    }
    final AppLayerSettings appLayerSettings = application.getAppLayerSettings(appTreeLayerNode);
    transactionTemplate.executeWithoutResult(status -> checkFeatureTypeRequestParams(
        service.findFeatureTypeForLayer(layer, featureSourceRepository), appLayerSettings, params));
  }

  /**
   * Checks the parameters of a WMS or WMTS request for an app layer with a feature type. Access to the attributes of
   * the features is restricted by Tailormap (attributes can be hidden in the feature type or app layer settings), so
   * for such a layer the viewer gets features through the Tailormap API and not with a GetFeatureInfo request to the
   * proxied service, which would return all attributes. A GetFeatureInfo request is denied, whether or not attributes
   * are hidden, so a response never needs to be filtered.
   *
   * <p>A CQL_FILTER (which is already checked to be a valid ECQL filter by {@link #checkOgcRequestParams}) may only
   * use attributes available in the viewer, otherwise a filter could be used to find out the values of hidden
   * attributes by whether features are drawn. Without a feature type Tailormap does not restrict attribute access,
   * the viewer uses GetFeatureInfo which returns all attributes.
   */
  static void checkFeatureTypeRequestParams(
      @Nullable TMFeatureType featureType, AppLayerSettings appLayerSettings, Map<String, String[]> params) {
    if (featureType == null) {
      return;
    }
    if ("getfeatureinfo".equalsIgnoreCase(getSingleParam(params, "REQUEST"))) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "GetFeatureInfo not allowed for proxied layer with a feature type");
    }
    String filter = getSingleParam(params, "CQL_FILTER");
    if (filter != null) {
      try {
        FilterUtil.parseFilter(filter, featureType, appLayerSettings);
      } catch (CQLException e) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CQL_FILTER parameter is invalid");
      }
    }
  }

  /**
   * Checks the parameters of a WMS or WMTS request so that only the app layer (or a layer allowed by the passthrough
   * configuration) can be requested from the proxied service. Only the operations needed by the viewer are allowed,
   * and the parameters which name the layer(s) to request are required for operations which return layer content.
   */
  void checkOgcRequestParams(
      GeoService service, GeoServiceLayer layer, GeoServiceProtocol protocol, Map<String, String[]> params) {
    String serviceParam = getSingleParam(params, "SERVICE");
    if (serviceParam != null && !protocol.getValue().equalsIgnoreCase(serviceParam)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid SERVICE parameter for proxy protocol");
    }

    String requestParam = getSingleParam(params, "REQUEST");
    Map<String, Set<String>> allowedRequests =
        GeoServiceProtocol.WMS.equals(protocol) ? WMS_REQUEST_LAYER_PARAMS : WMTS_REQUEST_LAYER_PARAMS;
    Set<String> requiredLayerParams =
        requestParam == null ? null : allowedRequests.get(requestParam.toLowerCase(Locale.ROOT));
    if (requiredLayerParams == null) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Missing or unsupported REQUEST parameter for proxy protocol");
    }

    for (String requiredParam : requiredLayerParams) {
      if (getSingleParam(params, requiredParam) == null) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing " + requiredParam + " parameter");
      }
    }

    // Check all parameters naming layers, also when they are not required for the requested operation
    for (String layerParam : LAYER_PARAMS) {
      String value = getSingleParam(params, layerParam);
      if (value == null) {
        continue;
      }
      if (value.indexOf(',') >= 0) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Multiple layers in " + layerParam + " parameter not supported");
      }
      checkLayerName(service, layer, protocol, value);
    }

    for (String forbiddenParam : FORBIDDEN_PARAMS) {
      if (hasParam(params, forbiddenParam)) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, forbiddenParam + " parameter not allowed for proxied services");
      }
    }

    // The viewer only sends a CQL_FILTER to GeoServer. Other servers may support CQL_FILTER with other functions,
    // so don't allow it for them.
    if (hasParam(params, "CQL_FILTER")) {
      if (service.getResolvedServerType() != ServerTypeEnum.GEOSERVER) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "CQL_FILTER parameter only allowed for GeoServer");
      }
      try {
        // Throws CQLException on invalid filter. GeoTools does not have the functions querySingle() and
        // queryCollection() GeoServer has, so this will throw if those are used. More specific checks or
        // allowlist for functions not needed.
        // We don't want to allow these functions as they may allow access to other feature types that the
        // service account Tailormap uses has access to, but the Tailormap user may not.
        String filter = getSingleParam(params, "CQL_FILTER");
        FilterUtil.parseFilter(filter);
      } catch (CQLException e) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CQL_FILTER parameter is invalid");
      }
    }
  }

  /**
   * The legend proxy uses the legend URL from the capabilities for the app layer. The request may add parameters to
   * enhance the legend image, but may not change which layer the legend is for.
   */
  static void checkLegendRequestParams(Map<String, String[]> params) {
    for (String param : LEGEND_FORBIDDEN_PARAMS) {
      if (hasParam(params, param)) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, param + " parameter not allowed for proxied legend");
      }
    }
  }

  private void checkLayerName(
      GeoService service, GeoServiceLayer layer, GeoServiceProtocol protocol, String layerNameParamValue) {
    if (layer.getName().equals(layerNameParamValue)) {
      return;
    }

    // On hi-DPI screens the viewer requests the configured substitute layer instead of the WMTS layer. WMS layers
    // don't have a substitute layer, so only allow it for WMTS.
    if (GeoServiceProtocol.WMTS.equals(protocol)) {
      GeoServiceLayerSettings layerSettings = service.getLayerSettings(layer.getName());
      if (layerSettings != null && layerNameParamValue.equals(layerSettings.getHiDpiSubstituteLayer())) {
        return;
      }
    }

    // check if layer matches any passthrough pattern, if not throw bad request
    if (proxyLayerPassthroughPatterns.stream().noneMatch(pattern -> {
      return Pattern.compile(pattern.formatted(Pattern.quote(layer.getName())))
          .matcher(layerNameParamValue)
          .matches();
    })) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Requested layer name does not match expected layer");
    }

    if (!proxyPassthroughHostNames.isEmpty()) {
      // check if host matches any passthrough hostname, if not throw bad request
      try {
        String geoServiceHostName = new URI(service.getUrl()).getHost();
        if (proxyPassthroughHostNames.stream()
            .noneMatch(hostname -> hostname.equalsIgnoreCase(geoServiceHostName))) {
          throw new ResponseStatusException(
              HttpStatus.BAD_REQUEST,
              "Requested service hostname does not match allowed hostnames for layer passthrough");
        }
      } catch (URISyntaxException e) {
        logger.error(
            "Invalid service URL \"{}\" for layer id {}: {}",
            service.getUrl(),
            layer.getId(),
            e.getMessage());
        throw new ResponseStatusException(
            HttpStatus.INTERNAL_SERVER_ERROR, "Invalid service URL in configuration");
      }
    }
  }

  private static boolean hasParam(Map<String, String[]> params, String name) {
    return params.keySet().stream().anyMatch(name::equalsIgnoreCase);
  }

  /**
   * Returns the value of a parameter (case-insensitive name), or null if not present. Multiple parameters with the
   * same name (in any case) or multiple values are rejected, because the proxied service may use another one than the
   * value checked here.
   */
  private static @Nullable String getSingleParam(Map<String, String[]> params, String name) {
    List<String> values = params.entrySet().stream()
        .filter(entry -> name.equalsIgnoreCase(entry.getKey()))
        .flatMap(entry -> Arrays.stream(entry.getValue()))
        .toList();
    if (values.size() > 1) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          LAYER_PARAMS.contains(name)
              ? "Multiple layers in " + name + " parameter not supported"
              : "Multiple " + name + " parameters not supported");
    }
    return values.isEmpty() ? null : values.getFirst();
  }

  /**
   * Log and create an exception for a (legend) URL from the service configuration or capabilities that cannot be
   * parsed or built, for instance because it contains unencoded characters. Without this a bare server error without
   * a message would be returned.
   */
  private static ResponseStatusException invalidServiceUrl(
      GeoService service, GeoServiceLayer layer, IllegalArgumentException e) {
    logger.error(
        "Invalid URL for proxying layer \"{}\" of service {}: {}",
        layer.getName(),
        service.getId(),
        e.getMessage());
    return new ResponseStatusException(
        HttpStatus.INTERNAL_SERVER_ERROR,
        "Invalid URL for proxying layer \"%s\" of service %s: %s"
            .formatted(layer.getName(), service.getId(), e.getMessage()),
        e);
  }

  private @Nullable URI buildLegendURI(GeoService service, GeoServiceLayer layer, HttpServletRequest request) {
    URI legendURI = GeoServiceHelper.getLayerLegendUrlFromStyles(service, layer);
    if (legendURI == null) {
      return null;
    }

    // If the original service legend URL is not a GetLegendGraphic request, do not add any parameters from the
    // incoming request and proxy the request as is
    String wmsRequest = getWmsRequest(legendURI);
    if (!"getlegendgraphic".equalsIgnoreCase(wmsRequest)) {
      return legendURI;
    }

    return addLegendRequestParams(legendURI, request.getParameterMap());
  }

  /**
   * Adds the allowed parameters ({@link #LEGEND_ALLOWED_PARAMS}) from the incoming request to a GetLegendGraphic URL,
   * for the style and scale of the legend and vendor-specific parameters to enhance the legend image. Other
   * parameters are ignored. Parameters which would change the layer of the legend are rejected earlier by
   * {@link #checkLegendRequestParams(Map)}.
   */
  static URI addLegendRequestParams(URI legendURI, @Nullable Map<String, String[]> requestParams) {
    UriComponentsBuilder uriComponentsBuilder = UriComponentsBuilder.fromUri(legendURI);
    MultiValueMap<String, String> legendParams =
        new LinkedMultiValueMap<>(uriComponentsBuilder.build(true).getQueryParams());
    if (requestParams != null) {
      requestParams.forEach((key, values) -> {
        if (values.length == 0 || !LEGEND_ALLOWED_PARAMS.contains(key.toUpperCase(Locale.ROOT))) {
          return;
        }
        // Replace the parameter case-insensitively, so it is not sent twice with different values
        String encodedKey = UriUtils.encode(key, StandardCharsets.UTF_8);
        legendParams.keySet().removeIf(encodedKey::equalsIgnoreCase);
        legendParams.add(encodedKey, UriUtils.encode(values[values.length - 1], StandardCharsets.UTF_8));
      });
    }
    uriComponentsBuilder.replaceQueryParams(legendParams);
    return uriComponentsBuilder.build(true).toUri();
  }

  private URI buildWMSUrl(GeoService service, HttpServletRequest request) {
    final UriComponentsBuilder originalServiceUrl = UriComponentsBuilder.fromUriString(service.getUrl());
    // request.getParameterMap() includes parameters from an application/x-www-form-urlencoded POST
    // body
    final MultiValueMap<String, String> requestParams = request.getParameterMap().entrySet().stream()
        .map(entry -> new AbstractMap.SimpleEntry<>(
            UriUtils.encode(entry.getKey(), StandardCharsets.UTF_8),
            Arrays.stream(entry.getValue())
                .map(value -> UriUtils.encode(value, StandardCharsets.UTF_8))
                .collect(Collectors.toList())))
        .collect(Collectors.toMap(
            Map.Entry::getKey, Map.Entry::getValue, (x, y) -> y, LinkedMultiValueMap::new));
    final MultiValueMap<String, String> params =
        buildOgcProxyRequestParams(originalServiceUrl.build(true).getQueryParams(), requestParams);
    originalServiceUrl.replaceQueryParams(params);
    return originalServiceUrl.build(true).toUri();
  }

  public static MultiValueMap<String, String> buildOgcProxyRequestParams(
      MultiValueMap<String, String> originalServiceParams, MultiValueMap<String, String> requestParams) {
    // Start with all the parameters from the request
    final MultiValueMap<String, String> params = new LinkedMultiValueMap<>(requestParams);

    // Never use the MapServer or QGIS Server MAP parameter from the request, also when the service URL has none
    // because the server gets it from an environment variable (MS_MAPFILE or QGIS_PROJECT_FILE)
    params.keySet().removeIf("MAP"::equalsIgnoreCase);

    // Add original service URL parameters if they are not required OGC params and not already set by the request
    // (case-insensitive)
    final List<String> ogcParams = List.of("SERVICE", "REQUEST", "VERSION");
    for (Map.Entry<String, List<String>> serviceParam : originalServiceParams.entrySet()) {
      String key = serviceParam.getKey();
      if (!ogcParams.contains(key.toUpperCase(Locale.ROOT))
          && params.keySet().stream().noneMatch(key::equalsIgnoreCase)) {
        params.put(key, serviceParam.getValue());
      }
    }
    return params;
  }

  private URI build3DTilesUrl(GeoService service, HttpServletRequest request) {
    // The URL in the GeoService refers to the location of the JSON file describing the tileset,
    // e.g. example.com/buildings/3dtiles. The paths to the subtrees and tiles of the tilesets do
    // not include the '/3dtiles' (or '/tileset.json') part of the path. Their paths are e.g.
    // example.com/buildings/subtrees/... or example.com/buildings/t/...
    final UriComponentsBuilder originalServiceUrl = UriComponentsBuilder.fromUriString(service.getUrl());
    String baseUrl = originalServiceUrl.build(true).toUriString();
    String[] parts = request.getRequestURI().split("/proxy/tiles3d/", 2);
    if (parts.length < 2) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid 3D tiles proxy path");
    }
    String pathToContent = parts[1];

    // Prevent path traversal
    if (pathToContent.contains("..") || pathToContent.contains("\\")) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid 3D tiles content path");
    }

    // Return service URL when the request is for the JSON file describing the tileset
    if (Objects.equals(pathToContent, TILES3D_DESCRIPTION_PATH)) {
      return UriComponentsBuilder.fromUriString(baseUrl).build(true).toUri();
    }

    // Remove the part of the service URL referring to the JSON file describing the tileset
    int lastSlashIndex = baseUrl.lastIndexOf('/');
    if (lastSlashIndex != -1) {
      baseUrl = baseUrl.substring(0, lastSlashIndex + 1);
    }

    // Return final URL with specific path to the tile or subtree
    String finalUrl = baseUrl + pathToContent;
    return UriComponentsBuilder.fromUriString(finalUrl).build(true).toUri();
  }

  private ResponseEntity<?> doProxy(URI uri, GeoService service, HttpServletRequest request) {
    HttpRequest.Builder requestBuilder = HttpRequest.newBuilder().timeout(requestTimeout);

    try {
      configureProxyRequestBuilderForUri(requestBuilder, uri, request);
    } catch (IllegalArgumentException e) {
      // For instance an unsupported URI scheme in the service URL
      logger.error("Invalid URL for proxying service {}: {}", service.getId(), e.getMessage());
      throw new ResponseStatusException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Invalid URL for proxying service %s: %s".formatted(service.getId(), e.getMessage()),
          e);
    }

    addForwardedForRequestHeaders(requestBuilder, request);

    try {
      passthroughRequestHeaders(
          requestBuilder,
          request,
          Set.of(
              ACCEPT,
              IF_MODIFIED_SINCE,
              IF_UNMODIFIED_SINCE,
              IF_MATCH,
              IF_NONE_MATCH,
              IF_RANGE,
              RANGE,
              REFERER,
              USER_AGENT));
    } catch (IllegalArgumentException e) {
      // HttpRequest.Builder.header() rejects header values with illegal characters
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Invalid request header for proxying: " + e.getMessage(), e);
    }

    if (service.getAuthentication() != null
        && service.getAuthentication().getMethod() == ServiceAuthentication.MethodEnum.PASSWORD) {
      setHttpBasicAuthenticationHeader(
          requestBuilder,
          service.getAuthentication().getUsername(),
          service.getAuthentication().getPassword());
    }

    final HttpResponse<InputStream> response;
    try {
      // TODO: close JPA connection before proxying
      response = this.httpClient.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofInputStream());
    } catch (HttpTimeoutException e) {
      // Also handles HttpConnectTimeoutException
      throw upstreamError(HttpStatus.GATEWAY_TIMEOUT, "Timeout proxying request to", uri, service, e);
    } catch (IOException | RuntimeException e) {
      throw upstreamError(HttpStatus.BAD_GATEWAY, "Error proxying request to", uri, service, e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw upstreamError(
          HttpStatus.SERVICE_UNAVAILABLE, "Interrupted while proxying request to", uri, service, e);
    }

    if (response.statusCode() == HttpStatus.UNAUTHORIZED.value()) {
      // The proxied service does not accept the configured credentials (or none are configured). Do not pass the
      // 401
      // on to the client: that would look like the user is not logged in to Tailormap, while the user can do
      // nothing
      // about it. A server might also 'hide' the layer instead of sending a 401, which can't be detected here.
      // It would be nice if these errors were available in the admin interface.
      closeQuietly(response.body());
      boolean hasCredentials = service.getAuthentication() != null
          && service.getAuthentication().getMethod() == ServiceAuthentication.MethodEnum.PASSWORD;
      String reason = hasCredentials
          ? "Proxied service %s did not accept the configured credentials"
          : "Proxied service %s requires authentication but no credentials are configured";
      logger.warn("{} (HTTP 401 from {})", reason.formatted(service.getId()), withoutUserInfoAndQuery(uri));
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, reason.formatted(service.getId()));
    }

    if (response.statusCode() == HttpStatus.OK.value()
        && GET.name().equals(request.getMethod())
        && isNotModified(request, response.headers())) {
      // Spring would turn the 200 response into a 304 Not Modified response itself when the passed through ETag
      // or
      // Last-Modified header matches the conditional request headers (when the proxied service ignores them), but
      // without closing the response body. That would keep the connection to the proxied service open, so handle
      // this here.
      closeQuietly(response.body());
      HttpHeaders headers =
          passthroughResponseHeaders(response.headers(), Set.of(CACHE_CONTROL, EXPIRES, LAST_MODIFIED, ETAG));
      addSecurityResponseHeaders(headers);
      return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
          .headers(headers)
          .build();
    }

    InputStreamResource body = new InputStreamResource(response.body());
    HttpHeaders headers = passthroughResponseHeaders(
        response.headers(),
        Set.of(
            CONTENT_TYPE,
            CONTENT_LENGTH,
            CONTENT_RANGE,
            CONTENT_DISPOSITION,
            CACHE_CONTROL,
            EXPIRES,
            LAST_MODIFIED,
            ETAG,
            PRAGMA));
    if (headers.getContentType() == null) {
      headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
    }
    addSecurityResponseHeaders(headers);
    return ResponseEntity.status(response.statusCode()).headers(headers).body(body);
  }

  /**
   * Add headers to limit what can be done with a proxied response, which is served from the Tailormap origin, with
   * the credentials of the service and for the session of the user.
   *
   * <ul>
   *   <li>{@code Cross-Origin-Resource-Policy: same-origin}: other sites can't load proxied URLs with {@code <img>}
   *       or {@code <script>} tags using the cookies of the user.
   *   <li>{@code Content-Security-Policy: sandbox}: HTML or SVG from the proxied service opened directly via the
   *       proxy URL can't run scripts in the Tailormap origin.
   *   <li>{@code Cache-Control: private} for logged-in users, see {@link #privateCacheControl(List)}.
   * </ul>
   */
  private static void addSecurityResponseHeaders(HttpHeaders headers) {
    headers.set(CROSS_ORIGIN_RESOURCE_POLICY, "same-origin");
    headers.set(CONTENT_SECURITY_POLICY, "sandbox");

    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && !(auth instanceof AnonymousAuthenticationToken)) {
      headers.set(CACHE_CONTROL, privateCacheControl(headers.getOrEmpty(CACHE_CONTROL)));
    }
  }

  /**
   * Rewrite the {@code Cache-Control} of the proxied service to {@code private} so a shared cache (reverse proxy,
   * CDN) in front of Tailormap does not serve a response for a logged-in user to others. The service may send
   * {@code public} for a layer that is only visible for logged-in users in Tailormap, or a service with credentials.
   * Only done for logged-in users: a response for an anonymous user is one any anonymous user can get. Without a
   * {@code Cache-Control} header a shared cache may cache a response heuristically, so then {@code private} is added
   * as well.
   *
   * @param cacheControl the Cache-Control header values of the proxied service
   * @return the Cache-Control header value with {@code private} instead of {@code public}, {@code s-maxage} removed
   *     and other directives such as {@code max-age} kept
   */
  static String privateCacheControl(List<String> cacheControl) {
    StringBuilder result = new StringBuilder("private");
    for (String value : cacheControl) {
      HeaderElement[] headerElements =
          BasicHeaderValueParser.INSTANCE.parseElements(value, new ParserCursor(0, value.length()));
      for (HeaderElement directive : headerElements) {
        String name = directive.getName().trim();
        if (name.isEmpty() || REMOVED_CACHE_CONTROL_DIRECTIVES.contains(name.toLowerCase(Locale.ROOT))) {
          continue;
        }
        result.append(", ").append(name);
        if (directive.getValue() != null) {
          result.append('=').append(formatCacheControlArgument(directive.getValue()));
        }
      }
    }
    return result.toString();
  }

  /**
   * Format a Cache-Control directive argument. Delta-seconds (max-age, stale-while-revalidate, ...) use the token
   * form, other arguments such as the field names of no-cache use the quoted-string form which RFC 9111 requires for
   * those.
   */
  private static String formatCacheControlArgument(String argument) {
    if (StringUtils.isNumeric(argument)) {
      return argument;
    }
    return '"' + argument.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
  }

  private static boolean isNotModified(HttpServletRequest request, java.net.http.HttpHeaders upstreamHeaders) {
    HttpHeaders headers = passthroughResponseHeaders(upstreamHeaders, Set.of(ETAG, LAST_MODIFIED));
    // getLastModified() returns -1 when the header is missing or invalid
    long lastModified = headers.getLastModified();
    if (headers.getETag() == null && lastModified < 0) {
      return false;
    }
    return new ServletWebRequest(request).checkNotModified(headers.getETag(), lastModified);
  }

  private static void closeQuietly(InputStream in) {
    try {
      in.close();
    } catch (IOException e) {
      logger.debug("Error closing proxied response body", e);
    }
  }

  /**
   * Log a failed request to the proxied service and create an exception to report it to the client. Only the scheme,
   * host, port and path of the URI are logged and reported, because the user info and query may contain credentials.
   * The request may also have a Basic authentication header, which is never logged.
   */
  private static ResponseStatusException upstreamError(
      HttpStatus status, String what, URI uri, GeoService service, Exception e) {
    String safeUri = withoutUserInfoAndQuery(uri);
    String reason = describeException(e);
    logger.warn("{} service {} at {}: {}", what, service.getId(), safeUri, reason);
    return new ResponseStatusException(status, "%s service at %s: %s".formatted(what, safeUri, reason), e);
  }

  /**
   * Describe an exception from the HTTP client. Some exceptions such as {@link java.net.ConnectException} have no
   * message but have a cause with a message, such as "Connection refused".
   */
  private static String describeException(Exception e) {
    if (e.getMessage() != null && !e.getMessage().isBlank()) {
      return e.getMessage();
    }
    for (Throwable t = e.getCause(); t != null; t = t.getCause()) {
      if (t.getMessage() != null && !t.getMessage().isBlank()) {
        return "%s: %s".formatted(e.getClass().getSimpleName(), t.getMessage());
      }
    }
    return e.getClass().getSimpleName();
  }

  static String withoutUserInfoAndQuery(URI uri) {
    try {
      return new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(), uri.getPath(), null, null).toString();
    } catch (URISyntaxException e) {
      return "(invalid URI)";
    }
  }
}
