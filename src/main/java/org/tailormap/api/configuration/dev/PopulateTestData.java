/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.configuration.dev;

import static org.tailormap.api.persistence.Configuration.HOME_PAGE;
import static org.tailormap.api.persistence.Configuration.PORTAL_MENU;
import static org.tailormap.api.persistence.json.GeoServiceProtocol.QUANTIZEDMESH;
import static org.tailormap.api.persistence.json.GeoServiceProtocol.TILES3D;
import static org.tailormap.api.persistence.json.GeoServiceProtocol.WMS;
import static org.tailormap.api.persistence.json.GeoServiceProtocol.WMTS;
import static org.tailormap.api.persistence.json.GeoServiceProtocol.XYZ;
import static org.tailormap.api.persistence.json.HiddenLayerFunctionalityEnum.ATTRIBUTE_LIST;
import static org.tailormap.api.persistence.json.HiddenLayerFunctionalityEnum.EXPORT;
import static org.tailormap.api.persistence.json.HiddenLayerFunctionalityEnum.FEATURE_INFO;
import static org.tailormap.api.security.AuthorisationService.ACCESS_TYPE_VIEW;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import org.apache.solr.client.solrj.SolrServerException;
import org.quartz.SchedulerException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.PropertyPlaceholderHelper;
import org.tailormap.api.admin.model.CapabilitiesLoadingEvent;
import org.tailormap.api.admin.model.TaskSchedule;
import org.tailormap.api.geotools.featuresources.AttachmentsHelper;
import org.tailormap.api.geotools.featuresources.FeatureSourceFactoryHelper;
import org.tailormap.api.geotools.featuresources.JDBCFeatureSourceHelper;
import org.tailormap.api.geotools.featuresources.WFSFeatureSourceHelper;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.ApplicationType;
import org.tailormap.api.persistence.Catalog;
import org.tailormap.api.persistence.Configuration;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.persistence.Group;
import org.tailormap.api.persistence.Page;
import org.tailormap.api.persistence.SearchIndex;
import org.tailormap.api.persistence.TMFeatureSource;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.persistence.Upload;
import org.tailormap.api.persistence.UploadCategory;
import org.tailormap.api.persistence.User;
import org.tailormap.api.persistence.helper.CapabilitiesLoadingProgressReporting;
import org.tailormap.api.persistence.helper.GeoServiceHelper;
import org.tailormap.api.persistence.json.AppContent;
import org.tailormap.api.persistence.json.AppLayerSettings;
import org.tailormap.api.persistence.json.AppSettings;
import org.tailormap.api.persistence.json.AppTreeLayerNode;
import org.tailormap.api.persistence.json.AppTreeLevelNode;
import org.tailormap.api.persistence.json.AppTreeNode;
import org.tailormap.api.persistence.json.AppUiSettings;
import org.tailormap.api.persistence.json.AttachmentAttributeType;
import org.tailormap.api.persistence.json.AttributeSettings;
import org.tailormap.api.persistence.json.AttributeValueSettings;
import org.tailormap.api.persistence.json.AuthorizationRule;
import org.tailormap.api.persistence.json.AuthorizationRuleDecision;
import org.tailormap.api.persistence.json.Bounds;
import org.tailormap.api.persistence.json.CatalogNode;
import org.tailormap.api.persistence.json.CombinationList;
import org.tailormap.api.persistence.json.FeatureTypeRef;
import org.tailormap.api.persistence.json.FeatureTypeTemplate;
import org.tailormap.api.persistence.json.Filter;
import org.tailormap.api.persistence.json.FilterEditConfiguration;
import org.tailormap.api.persistence.json.FilterGroup;
import org.tailormap.api.persistence.json.GeoServiceDefaultLayerSettings;
import org.tailormap.api.persistence.json.GeoServiceLayerSettings;
import org.tailormap.api.persistence.json.GeoServiceSettings;
import org.tailormap.api.persistence.json.JDBCConnectionProperties;
import org.tailormap.api.persistence.json.MenuItem;
import org.tailormap.api.persistence.json.PageTile;
import org.tailormap.api.persistence.json.ServiceAuthentication;
import org.tailormap.api.persistence.json.TailormapObjectRef;
import org.tailormap.api.persistence.json.TileLayerHiDpiMode;
import org.tailormap.api.persistence.json.WMSStyle;
import org.tailormap.api.repository.ApplicationRepository;
import org.tailormap.api.repository.CatalogRepository;
import org.tailormap.api.repository.ConfigurationRepository;
import org.tailormap.api.repository.FeatureSourceRepository;
import org.tailormap.api.repository.GeoServiceRepository;
import org.tailormap.api.repository.GroupRepository;
import org.tailormap.api.repository.PageRepository;
import org.tailormap.api.repository.SearchIndexRepository;
import org.tailormap.api.repository.UploadRepository;
import org.tailormap.api.repository.UserRepository;
import org.tailormap.api.scheduling.IndexTask;
import org.tailormap.api.scheduling.TMJobDataMap;
import org.tailormap.api.scheduling.Task;
import org.tailormap.api.scheduling.TaskManagerService;
import org.tailormap.api.scheduling.TaskType;
import org.tailormap.api.security.InternalAdminAuthentication;
import org.tailormap.api.service.UploadsService;
import org.tailormap.api.solr.SolrHelper;
import org.tailormap.api.solr.SolrService;
import org.tailormap.api.viewer.model.AppStyling;
import org.tailormap.api.viewer.model.Component;
import org.tailormap.api.viewer.model.ComponentConfig;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Populates entities to add services and applications to demo functionality, support development and use in integration
 * tests with a common set of test data. See README.md for usage details.
 */
@org.springframework.context.annotation.Configuration
@ConditionalOnProperty(name = "tailormap-api.database.populate-testdata", havingValue = "true")
public class PopulateTestData {

  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());
  private final ApplicationContext appContext;
  private final UserRepository userRepository;
  private final GroupRepository groupRepository;
  private final CatalogRepository catalogRepository;
  private final GeoServiceRepository geoServiceRepository;
  private final GeoServiceHelper geoServiceHelper;
  private final SolrService solrService;
  private final TaskManagerService taskManagerService;
  private final FeatureSourceRepository featureSourceRepository;
  private final ApplicationRepository applicationRepository;
  private final ConfigurationRepository configurationRepository;
  private final SearchIndexRepository searchIndexRepository;
  private final FeatureSourceFactoryHelper featureSourceFactoryHelper;
  private final UploadRepository uploadRepository;
  private final PageRepository pageRepository;
  // Inserts the test drawing, see DrawingService
  @SuppressWarnings("PMD.NoJdbcForConfigurationDatabase")
  private final JdbcClient jdbcClient;

  @Value("${spatial.dbs.connect:false}")
  private boolean connectToSpatialDbs;

  @Value("#{'${tailormap-api.database.populate-testdata.categories}'.split(',')}")
  private Set<String> categories;

  @Value("${spatial.dbs.localhost:true}")
  private boolean connectToSpatialDbsAtLocalhost;

  @Value("${tailormap-api.database.populate-testdata.admin-hashed-password}")
  private String adminHashedPassword;

  @Value("${tailormap-api.database.populate-testdata.management-hashed-password}")
  private String managementHashedPassword;

  @Value("${tailormap-api.database.populate-testdata.exit:false}")
  private boolean exit;

  @Value("${MAP5_URL:#{null}}")
  private String map5url;

  private final String tiles3dProxyUsername = "b3p";

  // Password is for proxying a public service for testing purposes, not really secret
  private final String tiles3dProxyPassword = "cOxPlJFWmtndFk0eVg5VdL";

  // Account on the test GeoServer that can read the layers in its "secured" workspace. Public test data, not secret
  private final String securedGeoServerUsername = "tailormap-secured";

  private final String securedGeoServerPassword = "XiUv8s076jYm_90cuDBlFA";

  @Value("${tailormap-api.solr-batch-size:1000}")
  private int solrBatchSize;

  @Value("${tailormap-api.solr-geometry-validation-rule:repairBuffer0}")
  private String solrGeometryValidationRule;

  @Value("${tailormap-api.timeout}")
  private int timeout;

  private static final String PROVINCIE_FEATURE_TYPE_NAME = "bestuurlijkegebieden:Provinciegebied";
  private static final String GEMEENTE_FEATURE_TYPE_NAME = "bestuurlijkegebieden:Gemeentegebied";
  private static final String NWB_WEGVAKKEN_FEATURE_TYPE_NAME = "nwbwegen:wegvakken";

  @SuppressWarnings("PMD.NoJdbcForConfigurationDatabase")
  public PopulateTestData(
      ApplicationContext appContext,
      UserRepository userRepository,
      GroupRepository groupRepository,
      CatalogRepository catalogRepository,
      GeoServiceRepository geoServiceRepository,
      GeoServiceHelper geoServiceHelper,
      SolrService solrService,
      TaskManagerService taskManagerService,
      FeatureSourceRepository featureSourceRepository,
      ApplicationRepository applicationRepository,
      ConfigurationRepository configurationRepository,
      FeatureSourceFactoryHelper featureSourceFactoryHelper,
      SearchIndexRepository searchIndexRepository,
      UploadRepository uploadRepository,
      PageRepository pageRepository,
      JdbcClient jdbcClient) {
    this.appContext = appContext;
    this.userRepository = userRepository;
    this.groupRepository = groupRepository;
    this.catalogRepository = catalogRepository;
    this.geoServiceRepository = geoServiceRepository;
    this.geoServiceHelper = geoServiceHelper;
    this.solrService = solrService;
    this.taskManagerService = taskManagerService;
    this.featureSourceRepository = featureSourceRepository;
    this.applicationRepository = applicationRepository;
    this.configurationRepository = configurationRepository;
    this.featureSourceFactoryHelper = featureSourceFactoryHelper;
    this.searchIndexRepository = searchIndexRepository;
    this.uploadRepository = uploadRepository;
    this.pageRepository = pageRepository;
    this.jdbcClient = jdbcClient;
  }

  @EventListener(ApplicationReadyEvent.class)
  @Transactional
  public void populate() throws Exception {
    InternalAdminAuthentication.setInSecurityContext();
    try {
      // Used in conjunction with tailormap-api.database.clean=true so the database has been cleaned
      // and the latest schema re-created
      createTestUsersAndGroups();
      createConfigurationTestData();
      if (categories.contains("catalog")) {
        createCatalogTestData();
      }
      if (categories.contains("apps")) {
        createAppTestData();
      }
      if (categories.contains("search-index")) {
        try {
          createSolrIndex();
        } catch (Exception e) {
          logger.error("Exception creating Solr Index for testdata (continuing)", e);
        }
      }
      if (categories.contains("search-index")) {
        createSearchIndexTasks();
      }
      if (categories.contains("pages")) {
        createPages();
      }
      logger.info("Test entities created");
      if (categories.contains("uploads")) {
        createUploads();
        logger.info("Test uploads created");
      }
      if (categories.contains("drawing")) {
        insertTestDrawing();
        logger.info("Test drawing created");
        try {
          insertDrawingStyle();
          logger.info("Test drawing style created");
        } catch (Exception e) {
          logger.error("Exception creating drawing style", e);
        }
      }
    } finally {
      InternalAdminAuthentication.clearSecurityContextAuthentication();
    }
    if (exit) {
      // Exit after transaction is completed - for 'mvn verify' to populate testdata before
      // integration tests
      new Thread(() -> {
            try {
              logger.info("Exiting in 10 seconds");
              Thread.sleep(10000);
            } catch (InterruptedException ignored) {
              // Ignore
            }
            SpringApplication.exit(appContext, () -> 0);
            System.exit(0);
          })
          .start();
    }
  }

  public void createTestUsersAndGroups() throws NoSuchElementException {
    Group groupFoo = new Group().setName("test-foo").setDescription("Used for integration tests.");
    groupRepository.save(groupFoo);

    Group groupBar = new Group().setName("test-bar").setDescription("Used for integration tests.");
    groupBar.addOrUpdateAdminProperty("group-property", true, true);
    groupBar.addOrUpdateAdminProperty("group-private-property", 999.9, false);
    groupRepository.save(groupBar);

    Group groupBaz = new Group().setName("test-baz").setDescription("Used for integration tests.");
    groupRepository.save(groupBaz);

    // Normal user
    User u = new User().setUsername("user").setPassword("{noop}user").setEmail("user@example.com");
    u.getGroups().addAll(List.of(groupFoo, groupBar, groupBaz));
    userRepository.save(u);

    // Foo only user
    u = new User()
        .setUsername("foo")
        .setPassword("{noop}foo")
        .setEmail("foo@example.com")
        .setName("Foo only user");
    u.getGroups().add(groupFoo);
    userRepository.save(u);

    u = new User()
        .setUsername("disabled")
        .setPassword("{noop}disabled")
        .setEmail("disabled@example.com")
        .setEnabled(false);
    userRepository.save(u);

    u = new User()
        .setUsername("expired")
        .setPassword("{noop}expired")
        .setEmail("expired@example.com")
        .setValidUntil(
            OffsetDateTime.now(ZoneId.systemDefault()).minusDays(1).toZonedDateTime());
    userRepository.save(u);

    // Superuser with all access
    u = new User().setUsername("tm-admin").setPassword(adminHashedPassword);
    u.addOrUpdateAdminProperty("some-property", "some-value", true);
    u.addOrUpdateAdminProperty("admin-property", "private-value", false);
    u.getGroups().add(groupRepository.findById(Group.ADMIN).orElseThrow());
    u.getGroups().add(groupBar);
    userRepository.save(u);

    u = new User().setUsername(Group.ACTUATOR).setPassword(managementHashedPassword);
    u.getGroups().add(groupRepository.findById(Group.ACTUATOR).orElseThrow());
    userRepository.save(u);
  }

  private final List<AuthorizationRule> ruleAnonymousRead = List.of(new AuthorizationRule()
      .groupName(Group.ANONYMOUS)
      .decisions(Map.of(ACCESS_TYPE_VIEW, AuthorizationRuleDecision.ALLOW)));

  private final List<AuthorizationRule> ruleLoggedIn = List.of(new AuthorizationRule()
      .groupName(Group.AUTHENTICATED)
      .decisions(Map.of(ACCESS_TYPE_VIEW, AuthorizationRuleDecision.ALLOW)));

  @SuppressWarnings("PMD.AvoidUsingHardCodedIP")
  private void createCatalogTestData() throws Exception {
    Catalog catalog = catalogRepository.findById(Catalog.MAIN).orElseThrow();
    CatalogNode rootCatalogNode = catalog.getNodes().getFirst();
    CatalogNode catalogNode = new CatalogNode().id("test").title("Test services");
    rootCatalogNode.addChildrenItem(catalogNode.getId());
    catalog.getNodes().add(catalogNode);

    String osmAttribution = "© [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors";

    Bounds rdTileGridExtent =
        new Bounds().minx(-285401.92).maxx(595401.92).miny(22598.08).maxy(903401.92);

    Upload legend = new Upload()
        .setCategory(UploadCategory.LEGEND)
        .setFilename("gemeentegebied-legend.png")
        .setMimeType("image/png")
        .setContent(new ClassPathResource("test/gemeentegebied-legend.png").getContentAsByteArray())
        .setLastModified(OffsetDateTime.now(ZoneId.systemDefault()));
    uploadRepository.save(legend);

    Upload pdokLogo = uploadRepository.save(new Upload()
        .setCategory(UploadCategory.LAYER_ATTACHED_FILE)
        .setFilename("pdok_logo.png")
        .setMimeType("image/png")
        .setDescription("PDOK logo for testing layer attached uploads")
        .setContent(new ClassPathResource("test/pdok_logo.png").getContentAsByteArray())
        .setLastModified(OffsetDateTime.now(ZoneId.systemDefault())));

    Collection<GeoService> services = List.of(
        new GeoService()
            .setId("omniscale")
            .setProtocol(WMS)
            .setTitle("Omniscale OpenStreetMap WMS (supports EPSG:3034 and many others)")
            .setNotes(
                "Omniscale WMS service for OpenStreetMap data in EPSG:3034 (ETRS89-extended / LCC Europe) projection."
                    + "\nThis service is used for testing and development purposes.")
            .setPublished(true)
            .setAuthorizationRules(ruleAnonymousRead)
            .setUrl("https://maps.omniscale.net/v2/demo/style.default/map?request=GetCapabilities")
            .setSettings(
                new GeoServiceSettings()
                    // The service actually doesn't require authentication, but does not have proper
                    // CORS headers, so we proxy it for testing purposes
                    .useProxy(true)
                    .serverType(GeoServiceSettings.ServerTypeEnum.QGIS)
                    .layerSettings(
                        Map.of(
                            "world",
                            new GeoServiceLayerSettings()
                                .title("Omniscale OpenStreetMap WMS")
                                // qgis allows passing a DPI parameter to get a higher
                                // resolution image, see
                                // https://docs.qgis.org/3.44/en/docs/server_manual/services/wms.html#wms-dpi
                                .hiDpiDisabled(false)
                                .attribution(
                                    "© 2026 [Omniscale](https://maps.omniscale.com/) · Map data: [OpenStreetMap](https://www.openstreetmap.org/copyright) (ODbL)")))),
        new GeoService()
            .setId("bgr-boden-bodengefaehrdungen")
            .setProtocol(WMS)
            .setTitle("BGR Boden: Bodengefährdungen")
            .setNotes("supports EPSG:3034")
            .setPublished(true)
            .setAuthorizationRules(ruleAnonymousRead)
            .setUrl(
                "https://services.bgr.de/arcgis/services/boden/bodengefaehrdungen/MapServer/WMSServer?request=GetCapabilities&service=WMS")
            .setSettings(new GeoServiceSettings()
                .layerSettings(Map.of(
                    "bgr",
                    new GeoServiceLayerSettings()
                        .title("Gefährdung der Böden in Deutschland")
                        .hiDpiDisabled(true)))),
        new GeoService()
            .setId("demo")
            .setProtocol(WMS)
            .setTitle("Demo")
            .setPublished(true)
            .setAuthorizationRules(ruleAnonymousRead)
            .setUrl("https://demo.tailormap.com/geoserver/geodata/ows?SERVICE=WMS"),
        new GeoService()
            .setId("osm")
            .setProtocol(XYZ)
            .setTitle("OSM")
            .setUrl("https://tile.openstreetmap.org/{z}/{x}/{y}.png")
            .setAuthorizationRules(ruleAnonymousRead)
            .setSettings(new GeoServiceSettings()
                .xyzCrs("EPSG:3857")
                .layerSettings(Map.of(
                    "xyz",
                    new GeoServiceLayerSettings()
                        .attribution(osmAttribution)
                        .maxZoom(19)))),
        // Layer settings configured later, using the same settings for this one and proxied one
        new GeoService()
            .setId("snapshot-geoserver")
            .setProtocol(WMS)
            .setTitle("Test GeoServer")
            .setUrl("https://snapshot.tailormap.nl/geoserver/wms")
            .setAuthorizationRules(ruleAnonymousRead)
            .setPublished(true),
        new GeoService()
            .setId("filtered-snapshot-geoserver")
            .setProtocol(WMS)
            .setTitle("Test GeoServer (with authorization rules)")
            .setUrl("https://snapshot.tailormap.nl/geoserver/wms")
            .setAuthorizationRules(List.of(
                new AuthorizationRule()
                    .groupName("test-foo")
                    .decisions(Map.of(ACCESS_TYPE_VIEW, AuthorizationRuleDecision.ALLOW)),
                new AuthorizationRule()
                    .groupName("test-baz")
                    .decisions(Map.of(ACCESS_TYPE_VIEW, AuthorizationRuleDecision.ALLOW))))
            .setSettings(new GeoServiceSettings()
                .layerSettings(Map.of(
                    "BGT",
                    new GeoServiceLayerSettings()
                        .addAuthorizationRulesItem(new AuthorizationRule()
                            .groupName("test-foo")
                            .decisions(Map.of(
                                ACCESS_TYPE_VIEW, AuthorizationRuleDecision.DENY)))
                        .addAuthorizationRulesItem(new AuthorizationRule()
                            .groupName("test-baz")
                            .decisions(Map.of(
                                ACCESS_TYPE_VIEW, AuthorizationRuleDecision.ALLOW))))))
            .setPublished(true),
        new GeoService()
            .setId("snapshot-geoserver-proxied")
            .setProtocol(WMS)
            .setTitle("Test GeoServer (proxied)")
            .setUrl("https://snapshot.tailormap.nl/geoserver/wms")
            .setAuthorizationRules(ruleAnonymousRead)
            .setSettings(new GeoServiceSettings().useProxy(true)),
        new GeoService()
            .setId("openbasiskaart")
            .setProtocol(WMTS)
            .setTitle("Openbasiskaart")
            .setUrl("https://www.openbasiskaart.nl/mapcache/wmts")
            .setAuthorizationRules(ruleAnonymousRead)
            .setSettings(new GeoServiceSettings()
                .defaultLayerSettings(new GeoServiceDefaultLayerSettings().attribution(osmAttribution))
                .layerSettings(Map.of(
                    "osm",
                    new GeoServiceLayerSettings()
                        .title("Openbasiskaart")
                        .hiDpiDisabled(false)
                        .hiDpiMode(TileLayerHiDpiMode.SUBSTITUTELAYERSHOWNEXTZOOMLEVEL)
                        .hiDpiSubstituteLayer("osm-hq")))),
        new GeoService()
            .setId("openbasiskaart-proxied")
            .setProtocol(WMTS)
            .setTitle("Openbasiskaart (proxied)")
            .setUrl("https://www.openbasiskaart.nl/mapcache/wmts")
            .setAuthorizationRules(ruleAnonymousRead)
            // The service actually doesn't require authentication, but also doesn't mind it
            // Just for testing
            .setAuthentication(new ServiceAuthentication()
                .method(ServiceAuthentication.MethodEnum.PASSWORD)
                .username("test")
                .password("test"))
            .setSettings(new GeoServiceSettings()
                .useProxy(true)
                .defaultLayerSettings(new GeoServiceDefaultLayerSettings().attribution(osmAttribution))
                .layerSettings(Map.of(
                    "osm",
                    new GeoServiceLayerSettings()
                        .hiDpiDisabled(false)
                        .hiDpiMode(TileLayerHiDpiMode.SUBSTITUTELAYERSHOWNEXTZOOMLEVEL)
                        .hiDpiSubstituteLayer("osm-hq")))),
        new GeoService()
            .setId("openbasiskaart-tms")
            .setProtocol(XYZ)
            .setTitle("Openbasiskaart (TMS)")
            .setUrl("https://openbasiskaart.nl/mapcache/tms/1.0.0/osm@rd/{z}/{x}/{-y}.png")
            .setAuthorizationRules(ruleAnonymousRead)
            .setSettings(
                new GeoServiceSettings()
                    .xyzCrs("EPSG:28992")
                    .defaultLayerSettings(
                        new GeoServiceDefaultLayerSettings().attribution(osmAttribution))
                    .layerSettings(
                        Map.of(
                            "xyz",
                            new GeoServiceLayerSettings()
                                .maxZoom(15)
                                .tileGridExtent(rdTileGridExtent)
                                .hiDpiDisabled(false)
                                .hiDpiMode(
                                    TileLayerHiDpiMode
                                        .SUBSTITUTELAYERTILEPIXELRATIOONLY)
                                .hiDpiSubstituteLayer(
                                    "https://openbasiskaart.nl/mapcache/tms/1.0.0/osm-hq@rd-hq/{z}/{x}/{-y}.png")))),
        new GeoService()
            .setId("pdok-hwh-luchtfotorgb")
            .setProtocol(WMTS)
            .setTitle("PDOK HWH luchtfoto")
            .setUrl("https://service.pdok.nl/hwh/luchtfotorgb/wmts/v1_0")
            .setAuthorizationRules(ruleAnonymousRead)
            .setPublished(true)
            .setSettings(new GeoServiceSettings()
                .defaultLayerSettings(new GeoServiceDefaultLayerSettings()
                    .attribution("© [Beeldmateriaal.nl](https://beeldmateriaal.nl)")
                    .hiDpiDisabled(false))
                .putLayerSettingsItem(
                    "Actueel_orthoHR", new GeoServiceLayerSettings().title("Luchtfoto"))),
        new GeoService()
            .setId("b3p-mapproxy-luchtfoto")
            .setProtocol(XYZ)
            .setTitle("Luchtfoto (TMS)")
            .setUrl("https://mapproxy.b3p.nl/tms/1.0.0/luchtfoto/EPSG28992/{z}/{x}/{-y}.jpeg")
            .setAuthorizationRules(ruleAnonymousRead)
            .setPublished(true)
            .setSettings(new GeoServiceSettings()
                .xyzCrs("EPSG:28992")
                .defaultLayerSettings(new GeoServiceDefaultLayerSettings()
                    .attribution("© [Beeldmateriaal.nl](https://beeldmateriaal.nl)")
                    .hiDpiDisabled(false))
                .layerSettings(Map.of(
                    "xyz",
                    new GeoServiceLayerSettings()
                        .maxZoom(14)
                        .tileGridExtent(rdTileGridExtent)
                        .hiDpiMode(TileLayerHiDpiMode.SHOWNEXTZOOMLEVEL)))),
        new GeoService()
            .setId("at-basemap")
            .setProtocol(WMTS)
            .setTitle("basemap.at")
            .setUrl("https://mapsneu.wien.gv.at/basemapneu/1.0.0/WMTSCapabilities.xml")
            .setAuthorizationRules(ruleAnonymousRead)
            .setPublished(true)
            .setSettings(new GeoServiceSettings()
                .defaultLayerSettings(new GeoServiceDefaultLayerSettings()
                    .attribution("© [basemap.at](https://basemap.at)")
                    .hiDpiDisabled(true))
                .layerSettings(Map.of(
                    "geolandbasemap",
                    new GeoServiceLayerSettings()
                        .title("Basemap")
                        .hiDpiDisabled(false)
                        .hiDpiMode(TileLayerHiDpiMode.SUBSTITUTELAYERTILEPIXELRATIOONLY)
                        .hiDpiSubstituteLayer("bmaphidpi"),
                    "bmaporthofoto30cm",
                    new GeoServiceLayerSettings()
                        .title("Orthophoto")
                        .hiDpiDisabled(false)))),
        new GeoService()
            .setId("pdok-kadaster-bestuurlijkegebieden")
            .setProtocol(WMS)
            .setUrl("https://service.pdok.nl/kadaster/brk-bestuurlijke-gebieden/wms/v1_0?service=WMS")
            .setAuthorizationRules(ruleAnonymousRead)
            .setSettings(new GeoServiceSettings()
                .defaultLayerSettings(new GeoServiceDefaultLayerSettings()
                    .description("This layer shows an administrative boundary.\n\n[logo]("
                        + UploadsService.UPLOAD_MARKDOWN_SCHEME + pdokLogo.getId() + ")"))
                // No attribution required: service is CC0
                .serverType(GeoServiceSettings.ServerTypeEnum.MAPSERVER)
                .useProxy(true)
                .putLayerSettingsItem(
                    "Gemeentegebied",
                    new GeoServiceLayerSettings()
                        .legendImageId(legend.getId().toString())))
            .setPublished(true)
            .setTitle("PDOK Kadaster bestuurlijke gebieden"),
        new GeoService()
            .setId("bestuurlijkegebieden-proxied")
            .setProtocol(WMS)
            .setUrl("https://service.pdok.nl/kadaster/brk-bestuurlijke-gebieden/wms/v1_0?service=WMS")
            .setAuthorizationRules(ruleAnonymousRead)
            // The service actually doesn't require authentication, but also doesn't mind it
            // Just for testing that proxied services with auth are not available in public
            // apps (even when logged in), in any controllers (map, proxy, features)
            .setAuthentication(new ServiceAuthentication()
                .method(ServiceAuthentication.MethodEnum.PASSWORD)
                .username("test")
                .password("test"))
            .setSettings(new GeoServiceSettings()
                // No attribution required: service is CC0
                .serverType(GeoServiceSettings.ServerTypeEnum.MAPSERVER)
                .useProxy(true))
            .setPublished(true)
            .setTitle("Bestuurlijke gebieden (proxied met auth)"),
        new GeoService()
            .setId("pdok-rws-nwbwegen")
            .setProtocol(WMS)
            .setUrl("https://service.pdok.nl/rws/nwbwegen/wms/v1_0?service=WMS")
            .setAuthorizationRules(ruleAnonymousRead)
            .setSettings(new GeoServiceSettings()
                // No attribution required: service is CC0
                .serverType(GeoServiceSettings.ServerTypeEnum.MAPSERVER))
            .setPublished(true)
            .setTitle("PDOK RWS Nationaal Wegenbestand"),
        // The same WMS services as above, with layers linked to a WFS feature source with an explicit
        // VERSION=1.1.0 in the URL
        new GeoService()
            .setId("pdok-bestuurlijkegebieden-wfs11")
            .setProtocol(WMS)
            .setUrl("https://service.pdok.nl/kadaster/brk-bestuurlijke-gebieden/wms/v1_0?service=WMS")
            .setAuthorizationRules(ruleAnonymousRead)
            .setSettings(new GeoServiceSettings()
                // No attribution required: service is CC0
                .serverType(GeoServiceSettings.ServerTypeEnum.MAPSERVER))
            .setPublished(true)
            .setTitle("PDOK Kadaster bestuurlijke gebieden (WFS 1.1.0)"),
        // Layers linked to the same-named collections of the global OGC API - Features service. GeoServer also
        // applies the viewer's attribute filters (CQL_FILTER) to the map.
        new GeoService()
            .setId("snapshot-geoserver-ogc-api-features")
            .setProtocol(WMS)
            .setTitle("Test GeoServer (OGC API - Features)")
            .setUrl("https://snapshot.tailormap.nl/geoserver/wms")
            .setAuthorizationRules(ruleAnonymousRead)
            .setSettings(new GeoServiceSettings().serverType(GeoServiceSettings.ServerTypeEnum.GEOSERVER))
            .setPublished(true),
        // Same WMS as "pdok-rws-nwbwegen", linked to the PDOK OGC API - Features collections. MapServer doesn't
        // filter the map.
        new GeoService()
            .setId("pdok-nwbwegen-ogc-api-features")
            .setProtocol(WMS)
            .setUrl("https://service.pdok.nl/rws/nwbwegen/wms/v1_0?service=WMS")
            .setAuthorizationRules(ruleAnonymousRead)
            .setSettings(new GeoServiceSettings()
                // No attribution required: service is CC0
                .serverType(GeoServiceSettings.ServerTypeEnum.MAPSERVER))
            .setPublished(true)
            .setTitle("PDOK RWS Nationaal Wegenbestand (OGC API - Features)"),
        new GeoService()
            .setId("geoserver-wfs11")
            .setProtocol(WMS)
            .setUrl("https://snapshot.tailormap.nl/geoserver/wms")
            .setAuthorizationRules(ruleAnonymousRead)
            .setPublished(true)
            .setTitle("Test GeoServer (WFS 1.1.0)"),
        new GeoService()
            .setId("geoserver-wfs20")
            .setProtocol(WMS)
            .setUrl("https://snapshot.tailormap.nl/geoserver/wms")
            .setAuthorizationRules(ruleAnonymousRead)
            .setPublished(true)
            .setTitle("Test GeoServer (WFS 2.0.0)"),
        // The layers in the "secured" workspace of the test GeoServer can only be read with credentials.
        // Without them, they are missing from the capabilities and DescribeFeatureType fails
        new GeoService()
            .setId("geoserver-secured")
            .setProtocol(WMS)
            .setUrl("https://snapshot.tailormap.nl/geoserver/wms")
            .setAuthorizationRules(ruleAnonymousRead)
            .setAuthentication(new ServiceAuthentication()
                .method(ServiceAuthentication.MethodEnum.PASSWORD)
                .username(securedGeoServerUsername)
                .password(securedGeoServerPassword))
            .setSettings(new GeoServiceSettings().useProxy(true))
            .setPublished(true)
            .setTitle("Test GeoServer (secured)"),
        new GeoService()
            .setId("3dbag_utrecht")
            .setProtocol(TILES3D)
            .setUrl("https://3dtilesnederland.nl/tiles/1.0/implicit/nederland/344.json")
            .setTitle("3D BAG Utrecht")
            .setPublished(true)
            .setAuthorizationRules(ruleAnonymousRead),
        new GeoService()
            .setId("ahn_terrain_model")
            .setProtocol(QUANTIZEDMESH)
            .setUrl(
                "https://api.pdok.nl/kadaster/3d-basisvoorziening/ogc/v1/collections/digitaalterreinmodel")
            .setTitle("AHN Terrain Model")
            .setPublished(true)
            .setAuthorizationRules(ruleAnonymousRead),
        new GeoService()
            .setId("3d_basisvoorziening_gebouwen_proxy")
            .setProtocol(TILES3D)
            .setUrl(
                "https://api.pdok.nl/kadaster/3d-basisvoorziening/ogc/v1_0/collections/gebouwen/3dtiles")
            .setTitle("3D Basisvoorziening Gebouwen Proxy")
            .setPublished(true)
            .setAuthorizationRules(ruleAnonymousRead)
            .setSettings(new GeoServiceSettings().useProxy(true)),
        new GeoService()
            .setId("3d_utrecht_proxied_auth")
            .setProtocol(TILES3D)
            .setUrl("https://snapshot.tailormap.nl/tiles3d-proxy/3dtiles")
            .setTitle("3D Utrecht Proxied with Authorization")
            .setPublished(true)
            .setAuthorizationRules(ruleAnonymousRead)
            .setAuthentication(new ServiceAuthentication()
                .method(ServiceAuthentication.MethodEnum.PASSWORD)
                .username(tiles3dProxyUsername)
                .password(tiles3dProxyPassword))
            .setSettings(new GeoServiceSettings().useProxy(true))
        // TODO MapServer WMS "https://wms.geonorge.no/skwms1/wms.adm_enheter_historisk"
        );

    if (map5url != null) {
      GeoServiceLayerSettings osmAttr = new GeoServiceLayerSettings().attribution(osmAttribution);
      GeoServiceLayerSettings map5Attr = new GeoServiceLayerSettings()
          .attribution("Kaarten: [Map5.nl](https://map5.nl), data: " + osmAttribution);
      services = new ArrayList<>(services);
      services.add(new GeoService()
          .setId("map5")
          .setProtocol(WMTS)
          .setTitle("Map5")
          .setUrl(map5url)
          .setAuthorizationRules(ruleAnonymousRead)
          .setSettings(new GeoServiceSettings()
              .defaultLayerSettings(new GeoServiceDefaultLayerSettings().hiDpiDisabled(true))
              .layerSettings(Map.of(
                  "openlufo",
                  new GeoServiceLayerSettings()
                      .attribution("© [Beeldmateriaal.nl](https://beeldmateriaal.nl), "
                          + osmAttribution),
                  "luforoadslabels",
                  osmAttr,
                  "map5topo",
                  new GeoServiceLayerSettings()
                      .attribution(map5Attr.getAttribution())
                      .hiDpiDisabled(false)
                      .hiDpiMode(TileLayerHiDpiMode.SUBSTITUTELAYERSHOWNEXTZOOMLEVEL)
                      .hiDpiSubstituteLayer("map5topo_hq"),
                  "map5topo_gray",
                  map5Attr,
                  "map5topo_simple",
                  map5Attr,
                  "map5topo_simple_gray",
                  map5Attr,
                  "opensimpletopo",
                  osmAttr,
                  "opensimpletopo_gray",
                  osmAttr,
                  "opentopo",
                  osmAttr,
                  "opentopo_gray",
                  osmAttr))));
    }

    for (GeoService geoService : services) {
      try {
        geoServiceHelper.loadServiceCapabilities(geoService);
      } catch (Exception e) {
        logger.error(
            "Error loading capabilities for {} service URL {}: {}, {}",
            geoService.getProtocol().getValue(),
            geoService.getUrl(),
            e.getClass(),
            e.getMessage());
      }

      geoServiceRepository.save(geoService);
      catalogNode.addItemsItem(new TailormapObjectRef()
          .kind(TailormapObjectRef.KindEnum.GEO_SERVICE)
          .id(geoService.getId()));
    }

    TMFeatureSource bestuurlijkeGebiedenWfs = new TMFeatureSource()
        .setProtocol(TMFeatureSource.Protocol.WFS)
        .setUrl("https://service.pdok.nl/kadaster/brk-bestuurlijke-gebieden/wfs/v1_0?service=WFS&VERSION=2.0.0")
        .setTitle("Bestuurlijke gebieden")
        .setNotes(
            "Overzicht van de bestuurlijke indeling van Nederland in gemeenten en provincies alsmede de rijksgrens. Gegevens zijn afgeleid uit de Basisregistratie Kadaster (BRK).");
    // A large WFS (wegvakken has over 1.6 million features) for testing paging and counting. No VERSION in the
    // URL, as configured by a user who reported an empty attribute list
    TMFeatureSource nwbWfs = new TMFeatureSource()
        .setProtocol(TMFeatureSource.Protocol.WFS)
        .setUrl("https://service.pdok.nl/rws/nwbwegen/wfs/v1_0?service=WFS")
        .setTitle("Nationaal Wegenbestand (NWB)");

    TMFeatureSource bestuurlijkeGebiedenWfs11 = new TMFeatureSource()
        .setProtocol(TMFeatureSource.Protocol.WFS)
        .setUrl("https://service.pdok.nl/kadaster/brk-bestuurlijke-gebieden/wfs/v1_0?service=WFS&VERSION=1.1.0")
        .setTitle("Bestuurlijke gebieden (WFS 1.1.0)");
    TMFeatureSource geoServerWfs11 = new TMFeatureSource()
        .setProtocol(TMFeatureSource.Protocol.WFS)
        .setUrl("https://snapshot.tailormap.nl/geoserver/wfs?VERSION=1.1.0")
        .setTitle("Test GeoServer (WFS 1.1.0)");
    TMFeatureSource geoServerWfs20 = new TMFeatureSource()
        .setProtocol(TMFeatureSource.Protocol.WFS)
        .setUrl("https://snapshot.tailormap.nl/geoserver/wfs?VERSION=2.0.0")
        .setTitle("Test GeoServer (WFS 2.0.0)");
    TMFeatureSource geoServerSecuredWfs20 = new TMFeatureSource()
        .setProtocol(TMFeatureSource.Protocol.WFS)
        .setUrl("https://snapshot.tailormap.nl/geoserver/wfs?VERSION=2.0.0")
        .setTitle("Test GeoServer (secured, WFS 2.0.0)")
        .setAuthentication(new ServiceAuthentication()
            .method(ServiceAuthentication.MethodEnum.PASSWORD)
            .username(securedGeoServerUsername)
            .password(securedGeoServerPassword));

    List<TMFeatureSource> testWFS = List.of(
        //            "demo",
        new TMFeatureSource()
            .setProtocol(TMFeatureSource.Protocol.WFS)
            .setUrl("https://demo.tailormap.com/geoserver/geodata/wfs")
            .setTitle("WFS for Demo")
            .setLinkedService(geoServiceRepository.findById("demo").orElseThrow()),
        //            "snapshot-geoserver",
        new TMFeatureSource()
            .setProtocol(TMFeatureSource.Protocol.WFS)
            .setUrl("https://snapshot.tailormap.nl/geoserver/wfs?")
            .setTitle("WFS for Test GeoServer")
            .setLinkedService(geoServiceRepository
                .findById("snapshot-geoserver")
                .orElseThrow()),
        bestuurlijkeGebiedenWfs,
        nwbWfs,
        bestuurlijkeGebiedenWfs11,
        geoServerWfs11,
        geoServerWfs20,
        geoServerSecuredWfs20);
    featureSourceRepository.saveAll(testWFS);

    CatalogNode wfsFeatureSourceCatalogNode =
        new CatalogNode().id("wfs_feature_sources").title("WFS feature sources");
    rootCatalogNode.addChildrenItem(wfsFeatureSourceCatalogNode.getId());
    catalog.getNodes().add(wfsFeatureSourceCatalogNode);

    for (TMFeatureSource featureSource : testWFS) {
      new WFSFeatureSourceHelper()
          .loadCapabilities(
              featureSource,
              timeout,
              (CapabilitiesLoadingProgressReporting) event -> {
                logger.debug("WFS loading: {}", event);
              },
              new CapabilitiesLoadingEvent()
                  .id(featureSource.getId().toString())
                  .title(featureSource.getTitle())
                  .startedAt(OffsetDateTime.now(ZoneId.systemDefault()))
                  .message("Loading capabilities for " + featureSource.getTitle()
                      + " feature source"));
      wfsFeatureSourceCatalogNode.addItemsItem(new TailormapObjectRef()
          .kind(TailormapObjectRef.KindEnum.FEATURE_SOURCE)
          .id(featureSource.getId().toString()));
    }

    String geodataPassword = "980f1c8A-25933b2";

    Map<String, TMFeatureSource> featureSources = Map.of(
        "postgis",
        new TMFeatureSource()
            .setProtocol(TMFeatureSource.Protocol.JDBC)
            .setTitle("PostGIS")
            .setJdbcConnection(new JDBCConnectionProperties()
                .dbtype(JDBCConnectionProperties.DbtypeEnum.POSTGIS)
                .host(connectToSpatialDbsAtLocalhost ? "127.0.0.1" : "postgis")
                .port(connectToSpatialDbsAtLocalhost ? 54322 : 5432)
                .database("geodata")
                .schema("public"))
            .setAuthentication(new ServiceAuthentication()
                .method(ServiceAuthentication.MethodEnum.PASSWORD)
                .username("geodata")
                .password(geodataPassword)),
        "postgis_osm",
        new TMFeatureSource()
            .setProtocol(TMFeatureSource.Protocol.JDBC)
            .setTitle("PostGIS OSM")
            .setJdbcConnection(new JDBCConnectionProperties()
                .dbtype(JDBCConnectionProperties.DbtypeEnum.POSTGIS)
                .host(connectToSpatialDbsAtLocalhost ? "127.0.0.1" : "postgis")
                .port(connectToSpatialDbsAtLocalhost ? 54322 : 5432)
                .database("geodata")
                .schema("osm"))
            .setAuthentication(new ServiceAuthentication()
                .method(ServiceAuthentication.MethodEnum.PASSWORD)
                .username("geodata")
                .password(geodataPassword)),
        "postgis_forms",
        new TMFeatureSource()
            .setProtocol(TMFeatureSource.Protocol.JDBC)
            .setTitle("PostGIS forms")
            .setJdbcConnection(new JDBCConnectionProperties()
                .dbtype(JDBCConnectionProperties.DbtypeEnum.POSTGIS)
                .host(connectToSpatialDbsAtLocalhost ? "127.0.0.1" : "postgis")
                .port(connectToSpatialDbsAtLocalhost ? 54322 : 5432)
                .database("geodata")
                .schema("forms"))
            .setAuthentication(new ServiceAuthentication()
                .method(ServiceAuthentication.MethodEnum.PASSWORD)
                .username("geodata")
                .password(geodataPassword)),
        "oracle",
        new TMFeatureSource()
            .setProtocol(TMFeatureSource.Protocol.JDBC)
            .setTitle("Oracle")
            .setJdbcConnection(new JDBCConnectionProperties()
                .dbtype(JDBCConnectionProperties.DbtypeEnum.ORACLE)
                .host(connectToSpatialDbsAtLocalhost ? "127.0.0.1" : "oracle")
                .database("/FREEPDB1")
                .schema("GEODATA")
                .additionalProperties(Map.of("connectionOptions", "?oracle.jdbc.J2EE13Compliant=true")))
            .setAuthentication(new ServiceAuthentication()
                .method(ServiceAuthentication.MethodEnum.PASSWORD)
                .username("geodata")
                .password(geodataPassword)),
        "sqlserver",
        new TMFeatureSource()
            .setProtocol(TMFeatureSource.Protocol.JDBC)
            .setTitle("MS SQL Server")
            .setJdbcConnection(new JDBCConnectionProperties()
                .dbtype(JDBCConnectionProperties.DbtypeEnum.SQLSERVER)
                .host(connectToSpatialDbsAtLocalhost ? "127.0.0.1" : "sqlserver")
                .database("geodata")
                .schema("dbo")
                .additionalProperties(Map.of("connectionOptions", ";encrypt=false")))
            .setAuthentication(new ServiceAuthentication()
                .method(ServiceAuthentication.MethodEnum.PASSWORD)
                .username("geodata")
                .password(geodataPassword)));
    featureSourceRepository.saveAll(featureSources.values());

    // Not in featureSources: they have no feature types to load or configure
    TMFeatureSource geoServerOgcApiFeatures = new TMFeatureSource()
        .setProtocol(TMFeatureSource.Protocol.OGC_API_FEATURES)
        .setUrl("https://snapshot.tailormap.nl/geoserver/ogc/features/v1")
        .setTitle("Test GeoServer (OGC API - Features)");
    featureSourceRepository.save(geoServerOgcApiFeatures);
    TMFeatureSource nwbWegenOgcApiFeatures = new TMFeatureSource()
        .setProtocol(TMFeatureSource.Protocol.OGC_API_FEATURES)
        .setUrl("https://api.pdok.nl/rws/nationaal-wegenbestand-wegen/ogc/v1")
        .setTitle("PDOK RWS Nationaal Wegenbestand (OGC API - Features)");
    featureSourceRepository.save(nwbWegenOgcApiFeatures);
    CatalogNode ogcApiFeaturesFeatureSourceCatalogNode = new CatalogNode()
        .id("ogc_api_features_feature_sources")
        .title("OGC API - Features feature sources")
        .addItemsItem(new TailormapObjectRef()
            .kind(TailormapObjectRef.KindEnum.FEATURE_SOURCE)
            .id(geoServerOgcApiFeatures.getId().toString()))
        .addItemsItem(new TailormapObjectRef()
            .kind(TailormapObjectRef.KindEnum.FEATURE_SOURCE)
            .id(nwbWegenOgcApiFeatures.getId().toString()));
    rootCatalogNode.addChildrenItem(ogcApiFeaturesFeatureSourceCatalogNode.getId());
    catalog.getNodes().add(ogcApiFeaturesFeatureSourceCatalogNode);

    // The collection ids are the same as the WMS layer names
    Map.of(
            "snapshot-geoserver-ogc-api-features",
            Map.entry(
                geoServerOgcApiFeatures,
                List.of("postgis:begroeidterreindeel", "postgis:kadastraal_perceel")),
            "pdok-nwbwegen-ogc-api-features",
            Map.entry(nwbWegenOgcApiFeatures, List.of("wegvakken")))
        .forEach((serviceId, featureSourceAndLayers) -> geoServiceRepository
            .findById(serviceId)
            .ifPresent(geoService -> {
              for (String layerName : featureSourceAndLayers.getValue()) {
                geoService
                    .getSettings()
                    .getLayerSettings()
                    .put(
                        layerName,
                        new GeoServiceLayerSettings()
                            .featureType(new FeatureTypeRef()
                                .featureSourceId(featureSourceAndLayers
                                    .getKey()
                                    .getId())
                                .featureTypeName(layerName)));
              }
              geoServiceRepository.save(geoService);
            }));

    geoServiceRepository.findById("pdok-kadaster-bestuurlijkegebieden").ifPresent(geoService -> {
      geoService
          .getSettings()
          .getLayerSettings()
          .put(
              "Provinciegebied",
              new GeoServiceLayerSettings()
                  .description("The administrative boundary of Dutch Provinces, connected to a WFS.")
                  .descriptionInPopup(true)
                  .featureType(new FeatureTypeRef()
                      .featureSourceId(bestuurlijkeGebiedenWfs.getId())
                      .featureTypeName(PROVINCIE_FEATURE_TYPE_NAME))
                  .title("Provinciegebied (WFS)"));
      // For testing paging: more features than fit on one page, and the WFS 2.0.0 server (MapServer) does not
      // return numberMatched in a page, so the total comes from a separate hits request
      geoService
          .getSettings()
          .getLayerSettings()
          .get("Gemeentegebied")
          .title("Gemeentegebied (WFS)")
          .description("The administrative boundary of Dutch Municipalities, connected to a WFS 2.0.0 which"
              + " does not return the total number of features.\n\n[logo]("
              + UploadsService.UPLOAD_MARKDOWN_SCHEME + pdokLogo.getId() + ")")
          .descriptionInPopup(true)
          .featureType(new FeatureTypeRef()
              .featureSourceId(bestuurlijkeGebiedenWfs.getId())
              .featureTypeName(GEMEENTE_FEATURE_TYPE_NAME));
      geoServiceRepository.save(geoService);
    });

    geoServiceRepository.findById("bestuurlijkegebieden-proxied").ifPresent(geoService -> {
      geoService
          .getSettings()
          .getLayerSettings()
          .put(
              "Provinciegebied",
              new GeoServiceLayerSettings()
                  .featureType(new FeatureTypeRef()
                      .featureSourceId(bestuurlijkeGebiedenWfs.getId())
                      .featureTypeName(PROVINCIE_FEATURE_TYPE_NAME))
                  .title("Provinciegebied (WFS, proxied met auth)"));
      geoServiceRepository.save(geoService);
    });

    geoServiceRepository.findById("pdok-rws-nwbwegen").ifPresent(geoService -> {
      geoService
          .getSettings()
          .putLayerSettingsItem(
              "wegvakken",
              new GeoServiceLayerSettings()
                  .featureType(new FeatureTypeRef()
                      .featureSourceId(nwbWfs.getId())
                      .featureTypeName(NWB_WEGVAKKEN_FEATURE_TYPE_NAME))
                  .title("Wegvakken (NWB, WFS)"));
      geoServiceRepository.save(geoService);
    });

    // For testing basic functionality such as paging with WFS 1.1.0, with both MapServer and GeoServer
    geoServiceRepository.findById("pdok-bestuurlijkegebieden-wfs11").ifPresent(geoService -> {
      geoService
          .getSettings()
          .putLayerSettingsItem(
              "Gemeentegebied",
              new GeoServiceLayerSettings()
                  .featureType(new FeatureTypeRef()
                      .featureSourceId(bestuurlijkeGebiedenWfs11.getId())
                      .featureTypeName(GEMEENTE_FEATURE_TYPE_NAME))
                  .title("Gemeentegebied (WFS 1.1.0)"));
      geoServiceRepository.save(geoService);
    });
    geoServiceRepository.findById("geoserver-wfs11").ifPresent(geoService -> {
      geoService
          .getSettings()
          .putLayerSettingsItem(
              "postgis:begroeidterreindeel",
              new GeoServiceLayerSettings()
                  .featureType(new FeatureTypeRef()
                      .featureSourceId(geoServerWfs11.getId())
                      .featureTypeName("postgis:begroeidterreindeel"))
                  .title("begroeidterreindeel (WFS 1.1.0)"));
      geoServiceRepository.save(geoService);
    });
    // GeoServer outputs circular arcs from the PostGIS BGT data as gml:ArcString in GML 3 (WFS 1.1.0 and 2.0.0)
    geoServiceRepository.findById("geoserver-wfs20").ifPresent(geoService -> {
      geoService
          .getSettings()
          .putLayerSettingsItem(
              "postgis:begroeidterreindeel",
              new GeoServiceLayerSettings()
                  .featureType(new FeatureTypeRef()
                      .featureSourceId(geoServerWfs20.getId())
                      .featureTypeName("postgis:begroeidterreindeel"))
                  .title("begroeidterreindeel (WFS 2.0.0)"));
      geoServiceRepository.save(geoService);
    });
    // GeoTools fetches the schema of a WFS 2.0.0 GetFeature response itself, which needs the credentials too
    geoServiceRepository.findById("geoserver-secured").ifPresent(geoService -> {
      geoService
          .getSettings()
          .putLayerSettingsItem(
              "secured:kast",
              new GeoServiceLayerSettings()
                  .featureType(new FeatureTypeRef()
                      .featureSourceId(geoServerSecuredWfs20.getId())
                      .featureTypeName("secured:kast"))
                  .title("kast (secured WFS 2.0.0)"));
      geoServiceRepository.save(geoService);
    });

    CatalogNode featureSourceCatalogNode =
        new CatalogNode().id("feature_sources").title("Test feature sources");
    rootCatalogNode.addChildrenItem(featureSourceCatalogNode.getId());
    catalog.getNodes().add(featureSourceCatalogNode);

    CatalogNode geoServiceAdminControllerNode =
        new CatalogNode().id("GeoServiceAdminController").title("GeoServiceAdminController test node");
    rootCatalogNode.addChildrenItem(geoServiceAdminControllerNode.getId());
    catalog.getNodes().add(geoServiceAdminControllerNode);
    CatalogNode featureSourceAdminControllerNode =
        new CatalogNode().id("FeatureSourceAdminController").title("FeatureSourceAdminController test node");
    rootCatalogNode.addChildrenItem(featureSourceAdminControllerNode.getId());
    catalog.getNodes().add(featureSourceAdminControllerNode);

    for (TMFeatureSource featureSource : featureSources.values()) {
      featureSourceCatalogNode.addItemsItem(new TailormapObjectRef()
          .kind(TailormapObjectRef.KindEnum.FEATURE_SOURCE)
          .id(featureSource.getId().toString()));
    }
    catalogRepository.save(catalog);

    if (connectToSpatialDbs) {
      featureSources.values().forEach(fs -> {
        try {
          if (fs.getProtocol() == TMFeatureSource.Protocol.JDBC) {
            new JDBCFeatureSourceHelper()
                .loadCapabilities(
                    fs,
                    timeout,
                    (CapabilitiesLoadingProgressReporting) event -> {
                      logger.debug("JDBC loading: {}", event);
                    },
                    new CapabilitiesLoadingEvent()
                        .id(fs.getId().toString())
                        .title(fs.getTitle())
                        .message("Loading JDBC capabilities for " + fs.getTitle()
                            + " feature source"));
          }
        } catch (Exception e) {
          logger.error("Error loading capabilities for feature source {}", fs.getTitle(), e);
        }
      });

      services.stream()
          // Set layer settings for both the proxied and non-proxied one
          .filter(s -> Set.of("snapshot-geoserver", "snapshot-geoserver-proxied")
              .contains(s.getId()))
          .forEach(s -> s.getSettings()
              .layerSettings(Map.of(
                  "postgis:begroeidterreindeel",
                  new GeoServiceLayerSettings()
                      .description("""
This layer shows data from https://www.postgis.net/

https://postgis.net/brand.svg""")
                      .featureType(new FeatureTypeRef()
                          .featureSourceId(featureSources
                              .get("postgis")
                              .getId())
                          .featureTypeName("begroeidterreindeel")),
                  "postgis:bak",
                  new GeoServiceLayerSettings()
                      .featureType(new FeatureTypeRef()
                          .featureSourceId(featureSources
                              .get("postgis")
                              .getId())
                          .featureTypeName("bak")),
                  "postgis:kadastraal_perceel",
                  new GeoServiceLayerSettings()
                      .description("cadastral parcel label points")
                      .featureType(new FeatureTypeRef()
                          .featureSourceId(featureSources
                              .get("postgis")
                              .getId())
                          .featureTypeName("kadastraal_perceel")),
                  "sqlserver:wegdeel",
                  new GeoServiceLayerSettings()
                      .attribution(
                          "CC BY 4.0 [BGT/Kadaster](https://www.nationaalgeoregister.nl/geonetwork/srv/api/records/2cb4769c-b56e-48fa-8685-c48f61b9a319)")
                      .description("""
This layer shows data from [MS SQL Server](https://learn.microsoft.com/en-us/sql/relational-databases/spatial/spatial-data-sql-server).

https://upload.wikimedia.org/wikipedia/commons/6/69/Microsoft_SQL_Server_Logo.png""")
                      .featureType(new FeatureTypeRef()
                          .featureSourceId(featureSources
                              .get("sqlserver")
                              .getId())
                          .featureTypeName("wegdeel")),
                  "oracle:WATERDEEL",
                  new GeoServiceLayerSettings()
                      .description("This layer shows data from Oracle Spatial.")
                      .featureType(new FeatureTypeRef()
                          .featureSourceId(featureSources
                              .get("oracle")
                              .getId())
                          .featureTypeName("WATERDEEL")),
                  "postgis:osm_polygon",
                  new GeoServiceLayerSettings()
                      .description("This layer shows OSM data from postgis.")
                      .featureType(new FeatureTypeRef()
                          .featureSourceId(featureSources
                              .get("postgis_osm")
                              .getId())
                          .featureTypeName("osm_polygon")),
                  "postgis:observation",
                  new GeoServiceLayerSettings()
                      .description(
                          "Observations for testing edit forms, such as combination lists.")
                      .featureType(new FeatureTypeRef()
                          .featureSourceId(featureSources
                              .get("postgis_forms")
                              .getId())
                          .featureTypeName("observation")))));
    }

    bestuurlijkeGebiedenWfs.getFeatureTypes().stream()
        .filter(ft -> ft.getName().equals(PROVINCIE_FEATURE_TYPE_NAME))
        .findFirst()
        .ifPresent(ft -> {
          ft.getSettings().addHideAttributesItem("identificatie");
          ft.getSettings().addHideAttributesItem("ligtInLandCode");
          ft.getSettings().addHideAttributesItem("fuuid");
          ft.getSettings().putAttributeSettingsItem("naam", new AttributeSettings().title("Naam"));
          ft.getSettings()
              .setTemplate(new FeatureTypeTemplate()
                  .templateLanguage("simple")
                  .markupLanguage("markdown")
                  .template("""
### Provincie
Deze provincie heet **{{naam}}** en ligt in _{{ligtInLandNaam}}_.

| Attribuut | Waarde             |
| --------- | ------------------ |
| `code`    | {{code}}           |
| `naam`    | {{naam}}           |
| `ligt in` | {{ligtInLandNaam}} |"""));
        });

    featureSources.get("postgis").getFeatureTypes().stream()
        .filter(ft -> ft.getName().equals("begroeidterreindeel"))
        .findFirst()
        .ifPresent(ft -> {
          ft.getSettings().addHideAttributesItem("terminationdate");
          ft.getSettings().addHideAttributesItem("geom_kruinlijn");
          ft.getSettings().putAttributeSettingsItem("gmlid", new AttributeSettings().title("GML ID"));
          ft.getSettings()
              .putAttributeSettingsItem("identificatie", new AttributeSettings().title("Identificatie"));
          ft.getSettings()
              .putAttributeSettingsItem(
                  "tijdstipregistratie", new AttributeSettings().title("Registratie"));
          ft.getSettings()
              .putAttributeSettingsItem(
                  "eindregistratie", new AttributeSettings().title("Eind registratie"));
          ft.getSettings().putAttributeSettingsItem("class", new AttributeSettings().title("Klasse"));
          ft.getSettings()
              .putAttributeSettingsItem("bronhouder", new AttributeSettings().title("Bronhouder"));
          ft.getSettings()
              .putAttributeSettingsItem("inonderzoek", new AttributeSettings().title("In onderzoek"));
          ft.getSettings()
              .putAttributeSettingsItem(
                  "relatievehoogteligging", new AttributeSettings().title("Relatieve hoogteligging"));
          ft.getSettings()
              .putAttributeSettingsItem("bgt_status", new AttributeSettings().title("BGT status"));
          ft.getSettings()
              .putAttributeSettingsItem("plus_status", new AttributeSettings().title("Plus-status"));
          ft.getSettings()
              .putAttributeSettingsItem(
                  "plus_fysiekvoorkomen", new AttributeSettings().title("Plus-fysiek voorkomen"));
          ft.getSettings()
              .putAttributeSettingsItem(
                  "begroeidterreindeeloptalud", new AttributeSettings().title("Op talud"));
          ft.getSettings().addAttributeOrderItem("identificatie");
          ft.getSettings().addAttributeOrderItem("bronhouder");
          ft.getSettings().addAttributeOrderItem("class");
          ft.getSettings()
              .addAttachmentAttributesItem(new AttachmentAttributeType()
                  .attributeName("bijlage")
                  .maxAttachmentSize(4_000_000L)
                  .mimeType("image/jpeg, image/svg+xml, .png, image/*"));
          try {
            AttachmentsHelper.createAttachmentTableForFeatureType(ft);
          } catch (IOException | SQLException e) {
            throw new RuntimeException("Failed to create attachments table", e);
          }
          ft.getSettings().addEditableAttributesItem("identificatie");
          ft.getSettings().addEditableAttributesItem("bronhouder");
          ft.getSettings().addEditableAttributesItem("class");
          ft.getSettings().addEditableAttributesItem("gmlid");
          ft.getSettings().addEditableAttributesItem("lv_publicatiedatum");
          ft.getSettings().addEditableAttributesItem("creationdate");
          ft.getSettings().addEditableAttributesItem("tijdstipregistratie");
          ft.getSettings().addEditableAttributesItem("eindregistratie");
          ft.getSettings().addEditableAttributesItem("terminationdate");
          ft.getSettings().addEditableAttributesItem("inonderzoek");
          ft.getSettings().addEditableAttributesItem("relatievehoogteligging");
          ft.getSettings().addEditableAttributesItem("bgt_status");
          ft.getSettings().addEditableAttributesItem("plus_status");
          ft.getSettings().addEditableAttributesItem("plus_fysiekvoorkomen");
          ft.getSettings().addEditableAttributesItem("begroeidterreindeeloptalud");
        });

    featureSources.get("postgis").getFeatureTypes().stream()
        .filter(ft -> ft.getName().equals("bak"))
        .findFirst()
        .ifPresent(ft -> {
          ft.getSettings().addHideAttributesItem("gmlid");
          ft.getSettings().addHideAttributesItem("lv_publicatiedatum");
          ft.getSettings().addHideAttributesItem("creationdate");
          ft.getSettings().addHideAttributesItem("tijdstipregistratie");
          ft.getSettings().addHideAttributesItem("eindregistratie");
          ft.getSettings().addHideAttributesItem("terminationdate");
          ft.getSettings().addHideAttributesItem("inonderzoek");
          ft.getSettings().addHideAttributesItem("relatievehoogteligging");
          ft.getSettings().addHideAttributesItem("bgt_status");
          ft.getSettings().addHideAttributesItem("plus_status");
          ft.getSettings().addHideAttributesItem("function_");
          ft.getSettings().addHideAttributesItem("plus_type");
        });

    featureSources.get("oracle").getFeatureTypes().stream()
        .filter(ft -> ft.getName().equals("WATERDEEL"))
        .findFirst()
        .ifPresent(ft -> {
          ft.getSettings()
              .addAttachmentAttributesItem(new AttachmentAttributeType()
                  .attributeName("bijlage")
                  .maxAttachmentSize(4_000_000L)
                  .mimeType("image/jpeg, image/svg+xml, .png, image/*"));
          try {
            AttachmentsHelper.createAttachmentTableForFeatureType(ft);
          } catch (IOException | SQLException e) {
            throw new RuntimeException("Failed to create attachments table", e);
          }
          ft.getSettings().addEditableAttributesItem("GMLID");
          ft.getSettings().addEditableAttributesItem("IDENTIFICATIE");
          ft.getSettings().addEditableAttributesItem("LV_PUBLICATIEDATUM");
          ft.getSettings().addEditableAttributesItem("CREATIONDATE");
          ft.getSettings().addEditableAttributesItem("TIJDSTIPREGISTRATIE");
          ft.getSettings().addEditableAttributesItem("EINDREGISTRATIE");
          ft.getSettings().addEditableAttributesItem("TERMINATIONDATE");
          ft.getSettings().addEditableAttributesItem("BRONHOUDER");
          ft.getSettings().addEditableAttributesItem("INONDERZOEK");
          ft.getSettings().addEditableAttributesItem("RELATIEVEHOOGTELIGGING");
          ft.getSettings().addEditableAttributesItem("BGT_STATUS");
          ft.getSettings().addEditableAttributesItem("PLUS_STATUS");
          ft.getSettings().addEditableAttributesItem("CLASS");
          ft.getSettings().addEditableAttributesItem("PLUS_TYPE");
        });
    featureSources.get("sqlserver").getFeatureTypes().stream()
        .filter(ft -> ft.getName().equals("wegdeel"))
        .findFirst()
        .ifPresent(ft -> {
          ft.getSettings()
              .addAttachmentAttributesItem(new AttachmentAttributeType()
                  .attributeName("bijlage")
                  .maxAttachmentSize(4_000_000L)
                  .mimeType("image/jpeg, image/svg+xml, .png, image/*"));
          try {
            AttachmentsHelper.createAttachmentTableForFeatureType(ft);
          } catch (IOException | SQLException e) {
            throw new RuntimeException("Failed to create attachments table", e);
          }
          ft.getSettings().addEditableAttributesItem("gmlid");
          ft.getSettings().addEditableAttributesItem("identificatie");
          ft.getSettings().addEditableAttributesItem("lv_publicatiedatum");
          ft.getSettings().addEditableAttributesItem("creationdate");
          ft.getSettings().addEditableAttributesItem("tijdstipregistratie");
          ft.getSettings().addEditableAttributesItem("eindregistratie");
          ft.getSettings().addEditableAttributesItem("terminationdate");
          ft.getSettings().addEditableAttributesItem("bronhouder");
          ft.getSettings().addEditableAttributesItem("inonderzoek");
          ft.getSettings().addEditableAttributesItem("relatievehoogteligging");
          ft.getSettings().addEditableAttributesItem("bgt_status");
          ft.getSettings().addEditableAttributesItem("plus_status");
          ft.getSettings().addEditableAttributesItem("function_");
          ft.getSettings().addEditableAttributesItem("plus_functiewegdeel");
          ft.getSettings().addEditableAttributesItem("plus_fysiekvoorkomenwegdeel");
          ft.getSettings().addEditableAttributesItem("surfacematerial");
          ft.getSettings().addEditableAttributesItem("wegdeeloptalud");
        });

    featureSources.get("postgis").getFeatureTypes().stream()
        .filter(ft -> ft.getName().equals("kadastraal_perceel"))
        .findFirst()
        .ifPresent(ft -> {
          ft.getSettings()
              .addAttachmentAttributesItem(new AttachmentAttributeType()
                  .attributeName("bijlage")
                  .maxAttachmentSize(4_000_000L)
                  .mimeType("image/jpeg, image/svg+xml, .png, image/*"));
          try {
            AttachmentsHelper.createAttachmentTableForFeatureType(ft);
          } catch (IOException | SQLException e) {
            throw new RuntimeException("Failed to create attachments table for kadastraal_perceel", e);
          }
          // hide primary key
          ft.getSettings().addHideAttributesItem("gml_id");
          // make some attributes editable
          ft.getSettings().addEditableAttributesItem("begin_geldigheid");
          ft.getSettings().addEditableAttributesItem("tijdstip_registratie");
        });

    featureSources.get("postgis_osm").getFeatureTypes().stream()
        .filter(ft -> ft.getName().equals("osm_polygon"))
        .findFirst()
        .ifPresent(ft -> {
          ft.getSettings().addEditableAttributesItem("osm_id");
          ft.getSettings().addEditableAttributesItem("building");
          ft.getSettings().addEditableAttributesItem("z_order");
        });

    featureSources.get("postgis_forms").getFeatureTypes().stream()
        .filter(ft -> ft.getName().equals("observation"))
        .findFirst()
        .ifPresent(ft -> {
          List.of(
                  "species_group",
                  "species",
                  "behaviour",
                  "stage",
                  "material",
                  "surveyor",
                  "surveyor_email",
                  "amount",
                  "remark")
              .forEach(ft.getSettings()::addEditableAttributesItem);
          // Allowed combinations of values. The feature with the remark "Stored values that do not match a
          // combination list" has a species which does not match its species group.
          ft.getSettings()
              .setCombinationLists(List.of(
                  new CombinationList()
                      .attributes(List.of("species_group", "species"))
                      .rows(List.of(
                          List.of("Birds", "House sparrow"),
                          List.of("Birds", "Great tit"),
                          List.of("Mammals", "Badger"),
                          List.of("Mammals", "Hedgehog"),
                          List.of("Survey", "Badger"))),
                  new CombinationList()
                      .attributes(List.of("species_group", "behaviour"))
                      .rows(List.of(
                          List.of("Birds", "Singing"),
                          List.of("Birds", "Nesting"),
                          List.of("Mammals", "Tracks"),
                          List.of("Mammals", "Burrow"))),
                  new CombinationList()
                      .attributes(List.of("species_group", "stage"))
                      .rows(List.of(
                          List.of("Birds", "Egg"),
                          List.of("Birds", "Juvenile"),
                          List.of("Birds", "Adult"),
                          List.of("Mammals", "Juvenile"),
                          List.of("Mammals", "Adult"))),
                  new CombinationList()
                      .attributes(List.of("species_group", "material"))
                      .rows(List.of(List.of("Survey", "Camera"), List.of("Survey", "Trap"))),
                  new CombinationList()
                      .attributes(List.of("surveyor", "surveyor_email"))
                      .rows(List.of(
                          List.of("Surveyor One", "one@example.com"),
                          List.of("Surveyor Four", "four@example.com"),
                          List.of("Surveyor Four", "survey@example.com")))));
        });
  }

  public void createAppTestData() throws Exception {
    Upload logo = new Upload()
        .setCategory(UploadCategory.APP_LOGO)
        .setFilename("gradient.svg")
        .setMimeType("image/svg+xml")
        .setContent(new ClassPathResource("test/gradient-logo.svg").getContentAsByteArray())
        .setLastModified(OffsetDateTime.now(ZoneId.systemDefault()));
    uploadRepository.save(logo);

    List<AppTreeNode> baseNodes = List.of(
        new AppTreeLayerNode()
            .objectType("AppTreeLayerNode")
            .id("lyr:openbasiskaart:osm")
            .serviceId("openbasiskaart")
            .layerName("osm")
            .visible(true),
        new AppTreeLayerNode()
            .objectType("AppTreeLayerNode")
            .id("lyr:pdok-hwh-luchtfotorgb:Actueel_orthoHR")
            .serviceId("pdok-hwh-luchtfotorgb")
            .layerName("Actueel_orthoHR")
            .visible(false));

    Application app = new Application()
        .setName("default")
        .setTitle("Tailormap demo")
        .setCrs("EPSG:28992")
        .setAuthorizationRules(ruleAnonymousRead)
        .setComponents(List.of(
            new Component()
                .type("SIMPLE_SEARCH")
                .config(new ComponentConfig()
                    .enabled(true)
                    .putAdditionalProperty("municipalities", List.of("0344"))),
            new Component().type("EDIT").config(new ComponentConfig().enabled(true)),
            new Component()
                .type("TOC")
                .config(new ComponentConfig()
                    .enabled(true)
                    .putAdditionalProperty("showEditLayerIcon", true)),
            new Component()
                .type("COORDINATE_LINK_WINDOW")
                .config(new ComponentConfig()
                    .enabled(true)
                    .putAdditionalProperty(
                        "urls",
                        List.of(
                            Map.of(
                                "id",
                                "google-maps",
                                "url",
                                "https://www.google.com/maps/@[lat],[lon],18z",
                                "alias",
                                "Google Maps",
                                "projection",
                                "EPSG:4326"),
                            Map.of(
                                "id",
                                "tm-demo",
                                "url",
                                "https://demo.tailormap.com/#@[X],[Y],18",
                                "alias",
                                "Tailormap demo",
                                "projection",
                                "EPSG:28992"))))))
        .setContentRoot(new AppContent()
            .addBaseLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root-base-layers")
                .root(true)
                .title("Base layers")
                .childrenIds(List.of(
                    "lyr:openbasiskaart:osm",
                    "lyr:pdok-hwh-luchtfotorgb:Actueel_orthoHR",
                    "lyr:openbasiskaart-proxied:osm",
                    "lyr:openbasiskaart-tms:xyz",
                    "lyr:b3p-mapproxy-luchtfoto:xyz")))
            .addBaseLayerNodesItem(
                // This layer from a secured proxied service should not be proxyable in a
                // public app, see test_wms_secured_proxy_not_in_public_app() testcase
                new AppTreeLayerNode()
                    .objectType("AppTreeLayerNode")
                    .id("lyr:openbasiskaart-proxied:osm")
                    .serviceId("openbasiskaart-proxied")
                    .layerName("osm")
                    .visible(false))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:openbasiskaart-tms:xyz")
                .serviceId("openbasiskaart-tms")
                .layerName("xyz")
                .visible(false))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:b3p-mapproxy-luchtfoto:xyz")
                .serviceId("b3p-mapproxy-luchtfoto")
                .layerName("xyz")
                .visible(false))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root")
                .root(true)
                .title("Layers")
                .childrenIds(List.of(
                    "lvl:wfs", "lvl:ogc-api-features", "lvl:jdbc", "lvl:proxied", "lvl:archeo")))
            // WFS feature sources for testing paging, counting and sorting
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("lvl:wfs")
                .title("WFS")
                .description(
                    "Layers with a WFS feature source, from MapServer (PDOK) and GeoServer, with WFS 1.1.0 and 2.0.0.")
                .childrenIds(List.of(
                    "lyr:pdok-kadaster-bestuurlijkegebieden:Provinciegebied",
                    "lyr:pdok-kadaster-bestuurlijkegebieden:Gemeentegebied",
                    "lyr:pdok-rws-nwbwegen:wegvakken",
                    "lyr:pdok-bestuurlijkegebieden-wfs11:Gemeentegebied",
                    "lyr:geoserver-wfs11:postgis:begroeidterreindeel",
                    "lyr:geoserver-wfs20:postgis:begroeidterreindeel")))
            // WFS 2.0.0 (MapServer), for testing hidden functionality: feature info, attribute list and
            // export are hidden in this app (see the app layer settings)
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:pdok-kadaster-bestuurlijkegebieden:Provinciegebied")
                .serviceId("pdok-kadaster-bestuurlijkegebieden")
                .layerName("Provinciegebied")
                .visible(true))
            // WFS 2.0.0 (MapServer) which does not return numberMatched, for testing paging with an
            // unknown total
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:pdok-kadaster-bestuurlijkegebieden:Gemeentegebied")
                .serviceId("pdok-kadaster-bestuurlijkegebieden")
                .layerName("Gemeentegebied")
                .visible(true))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:pdok-rws-nwbwegen:wegvakken")
                .serviceId("pdok-rws-nwbwegen")
                .layerName("wegvakken")
                .visible(false))
            // WFS 1.1.0 (MapServer)
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:pdok-bestuurlijkegebieden-wfs11:Gemeentegebied")
                .serviceId("pdok-bestuurlijkegebieden-wfs11")
                .layerName("Gemeentegebied")
                .visible(false))
            // WFS 1.1.0 (GeoServer)
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:geoserver-wfs11:postgis:begroeidterreindeel")
                .serviceId("geoserver-wfs11")
                .layerName("postgis:begroeidterreindeel")
                .visible(false))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:geoserver-wfs20:postgis:begroeidterreindeel")
                .serviceId("geoserver-wfs20")
                .layerName("postgis:begroeidterreindeel")
                .visible(false))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("lvl:ogc-api-features")
                .title("OGC API - Features")
                .description(
                    "Layers with an OGC API - Features feature source, read directly by the viewer.")
                .childrenIds(List.of(
                    "lyr:snapshot-geoserver-ogc-api-features:postgis:begroeidterreindeel",
                    "lyr:snapshot-geoserver-ogc-api-features:postgis:kadastraal_perceel",
                    "lyr:pdok-nwbwegen-ogc-api-features:wegvakken")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver-ogc-api-features:postgis:begroeidterreindeel")
                .serviceId("snapshot-geoserver-ogc-api-features")
                .layerName("postgis:begroeidterreindeel")
                .visible(false))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver-ogc-api-features:postgis:kadastraal_perceel")
                .serviceId("snapshot-geoserver-ogc-api-features")
                .layerName("postgis:kadastraal_perceel")
                .visible(false))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:pdok-nwbwegen-ogc-api-features:wegvakken")
                .serviceId("pdok-nwbwegen-ogc-api-features")
                .layerName("wegvakken")
                .visible(false))
            // JDBC feature sources for testing the different spatial databases
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("lvl:jdbc")
                .title("JDBC")
                .description("Layers with a JDBC feature source, from PostGIS, SQL Server and Oracle.")
                .childrenIds(List.of(
                    "lyr:snapshot-geoserver:postgis:begroeidterreindeel",
                    "lyr:snapshot-geoserver:postgis:bak",
                    "lyr:snapshot-geoserver:postgis:kadastraal_perceel",
                    "lyr:snapshot-geoserver:postgis:osm_polygon",
                    "lyr:snapshot-geoserver:sqlserver:wegdeel",
                    "lyr:snapshot-geoserver:oracle:WATERDEEL",
                    "lyr:snapshot-geoserver:BGT")))
            // PostGIS: editing, preset filters, selected styles, hidden and read-only attributes, search
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:postgis:begroeidterreindeel")
                .serviceId("snapshot-geoserver")
                .layerName("postgis:begroeidterreindeel")
                .visible(true))
            // PostGIS: description from the WMS layer abstract, attributes hidden in the feature type
            // settings, not editable
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:postgis:bak")
                .serviceId("snapshot-geoserver")
                .layerName("postgis:bak")
                .visible(false))
            // PostGIS points: attachments, read-only attribute, slider filter, search
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:postgis:kadastraal_perceel")
                .serviceId("snapshot-geoserver")
                .layerName("postgis:kadastraal_perceel")
                .visible(false))
            // PostGIS in EPSG:3857: layer bounds reprojection, editable without attachment attributes
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:postgis:osm_polygon")
                .serviceId("snapshot-geoserver")
                .layerName("postgis:osm_polygon")
                .visible(false))
            // SQL Server: editing, search
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:sqlserver:wegdeel")
                .serviceId("snapshot-geoserver")
                .layerName("sqlserver:wegdeel")
                .visible(true))
            // Oracle: editing, title, description, opacity and attribution from the app layer settings
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:oracle:WATERDEEL")
                .serviceId("snapshot-geoserver")
                .layerName("oracle:WATERDEEL")
                .visible(true))
            // WMS layer group combining the layers above, with authorization rules
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:BGT")
                .serviceId("snapshot-geoserver")
                .layerName("BGT")
                .visible(false))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("lvl:proxied")
                .title("Proxied")
                .description("Layers from services which are proxied by Tailormap.")
                .childrenIds(List.of(
                    "lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel",
                    "lyr:bestuurlijkegebieden-proxied:Provinciegebied")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel")
                .serviceId("snapshot-geoserver-proxied")
                .layerName("postgis:begroeidterreindeel")
                .visible(false))
            // This is a layer from proxied service with auth that should also not be
            // visible, but it has a feature source attached, should also be denied for
            // features access and not be included in TOC
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:bestuurlijkegebieden-proxied:Provinciegebied")
                .serviceId("bestuurlijkegebieden-proxied")
                .layerName("Provinciegebied")
                .visible(false))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("lvl:archeo")
                .title("Archeology")
                .childrenIds(List.of("lyr:demo:geomorfologie")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:demo:geomorfologie")
                .serviceId("demo")
                .layerName("geomorfologie")
                .visible(true)))
        .setStyling(new AppStyling().logo(logo.getId().toString()))
        .setSettings(new AppSettings()
            .putLayerSettingsItem("lyr:openbasiskaart:osm", new AppLayerSettings().title("Openbasiskaart"))
            .putLayerSettingsItem(
                "lyr:pdok-hwh-luchtfotorgb:Actueel_orthoHR", new AppLayerSettings().title("Luchtfoto"))
            .putLayerSettingsItem(
                "lyr:openbasiskaart-proxied:osm",
                new AppLayerSettings().title("Openbasiskaart (proxied)"))
            .putLayerSettingsItem(
                "lyr:snapshot-geoserver:oracle:WATERDEEL",
                new AppLayerSettings()
                    .opacity(50)
                    .title("Waterdeel overridden title")
                    .editable(true)
                    .description("This is the layer description from the app layer setting.")
                    .attribution(
                        "CC BY 4.0 [BGT/Kadaster](https://www.nationaalgeoregister.nl/geonetwork/srv/api/records/2cb4769c-b56e-48fa-8685-c48f61b9a319)"))
            .putLayerSettingsItem(
                "lyr:snapshot-geoserver:postgis:osm_polygon",
                new AppLayerSettings()
                    .description("OpenStreetMap polygon data in EPSG:3857")
                    .opacity(60)
                    .editable(true)
                    .title("OSM Polygon (EPSG:3857)")
                    .attribution(
                        "© [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors"))
            .putLayerSettingsItem(
                "lyr:snapshot-geoserver:postgis:begroeidterreindeel",
                new AppLayerSettings()
                    .editable(true)
                    .addHideAttributesItem("begroeidterreindeeloptalud")
                    .addReadOnlyAttributesItem("eindregistratie")
                    .selectedStyles(
                        List.of(
                            new WMSStyle()
                                .name("begroeidterreindeel")
                                .title("Visualisatie van de begroeide terreindelen")
                                .abstractText(
                                    "Deze stylesheet bevat de regels voor de visualisatie van het objecttype Begroeid Terreindeel")
                                .legendUrl(
                                    URI.create(
                                        "https://snapshot.tailormap.nl/geoserver/ows?service=WMS&version=1.3.0&request=GetLegendGraphic&format=image%2Fpng&width=20&height=20&layer=test%3Apostgis_begroeidterreindeel")),
                            new WMSStyle()
                                .name("purple_polygon")
                                .title("purple_polygon")
                                .abstractText(null)
                                .legendUrl(
                                    URI.create(
                                        "https://snapshot.tailormap.nl/geoserver/ows?service=WMS&version=1.3.0&request=GetLegendGraphic&format=image%2Fpng&width=20&height=20&layer=test%3Apostgis_begroeidterreindeel&style=purple_polygon")))))
            .putLayerSettingsItem(
                "lyr:snapshot-geoserver:postgis:kadastraal_perceel",
                new AppLayerSettings().editable(true).addReadOnlyAttributesItem("aanduiding"))
            .putLayerSettingsItem(
                "lyr:snapshot-geoserver:sqlserver:wegdeel",
                new AppLayerSettings()
                    .editable(true)
                    // The wegdeel feature type has no hidden attributes, only the app layer hides
                    // this attribute
                    .addHideAttributesItem("eindregistratie"))
            .putLayerSettingsItem(
                "lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel",
                new AppLayerSettings().editable(false))
            .putLayerSettingsItem(
                "lyr:pdok-kadaster-bestuurlijkegebieden:Provinciegebied",
                // Overrides the WFS title and description of the service layer settings, because WFS
                // functionality is hidden in this app
                new AppLayerSettings()
                    .title("Provinciegebied (reference layer)")
                    .description(
                        "The administrative boundary of Dutch Provinces, connected to a WFS. Feature"
                            + " info, the attribute list and export are hidden for this layer, but it can still be"
                            + " used as reference layer for spatial filtering, for snapping and for copying"
                            + " geometries when drawing or editing.")
                    .hiddenFunctionality(Set.of(FEATURE_INFO, ATTRIBUTE_LIST, EXPORT)))
            .addFilterGroupsItem(new FilterGroup()
                .id("filtergroup1")
                .source("PRESET")
                .type(FilterGroup.TypeEnum.ATTRIBUTE)
                .layerIds(List.of("lyr:snapshot-geoserver:postgis:begroeidterreindeel"))
                .operator(FilterGroup.OperatorEnum.AND)
                .addFiltersItem(new Filter()
                    .id("filter1")
                    .type(Filter.TypeEnum.ATTRIBUTE)
                    .condition(Filter.ConditionEnum.BEFORE)
                    .addValueItem("2025-06-05")
                    .attribute("creationdate")
                    .attributeType(Filter.AttributeTypeEnum.DATE))
                .addFiltersItem(new Filter()
                    .id("filter2")
                    .type(Filter.TypeEnum.ATTRIBUTE)
                    .condition(Filter.ConditionEnum.UNIQUE_VALUES)
                    .addValueItem("bodembedekkers")
                    .addValueItem("bosplantsoen")
                    .addValueItem("gras- en kruidachtigen")
                    .attribute("plus_fysiekvoorkomen")
                    .attributeType(Filter.AttributeTypeEnum.STRING)
                    .editConfiguration(new FilterEditConfiguration()
                        .filterTool(FilterEditConfiguration.FilterToolEnum.CHECKBOX)
                        .attributeValuesSettings(List.of(
                            new AttributeValueSettings()
                                .value("bodembedekkers")
                                .initiallySelected(true)
                                .selectable(true)
                                .alias("Bodembedekkers"),
                            new AttributeValueSettings()
                                .value("bosplantsoen")
                                .initiallySelected(true)
                                .selectable(true)
                                .alias("Bosplantsoen"),
                            new AttributeValueSettings()
                                .value("gras- en kruidachtigen")
                                .initiallySelected(true)
                                .selectable(true)
                                .alias("Gras- en kruidachtigen"),
                            new AttributeValueSettings()
                                .value("griend en hakhout")
                                .initiallySelected(false)
                                .selectable(true),
                            new AttributeValueSettings()
                                .value("heesters")
                                .initiallySelected(false)
                                .selectable(true),
                            new AttributeValueSettings()
                                .value("planten")
                                .initiallySelected(false)
                                .selectable(true),
                            new AttributeValueSettings()
                                .value("struikrozen")
                                .initiallySelected(false)
                                .selectable(true),
                            new AttributeValueSettings()
                                .value("waardeOnbekend")
                                .initiallySelected(false)
                                .selectable(true))))))
            .addFilterGroupsItem(new FilterGroup()
                .id("filtergroup2")
                .source("PRESET")
                .type(FilterGroup.TypeEnum.ATTRIBUTE)
                .layerIds(List.of("lyr:snapshot-geoserver:postgis:kadastraal_perceel"))
                .operator(FilterGroup.OperatorEnum.AND)
                .addFiltersItem(new Filter()
                    .id("filter3")
                    .type(Filter.TypeEnum.ATTRIBUTE)
                    .condition(Filter.ConditionEnum.u)
                    .addValueItem("1")
                    .addValueItem("12419")
                    .attribute("perceelnummer")
                    .attributeType(Filter.AttributeTypeEnum.DOUBLE)
                    .editConfiguration(new FilterEditConfiguration()
                        .filterTool(FilterEditConfiguration.FilterToolEnum.SLIDER)
                        .initialLowerValue(1d)
                        .initialUpperValue(12419d)
                        .minimumValue(1d)
                        .maximumValue(12419d)))));

    app.getContentRoot().getBaseLayerNodes().addAll(baseNodes);
    app.setInitialExtent(
        new Bounds().minx(130011d).miny(458031d).maxx(132703d).maxy(459995d));
    app.setMaxExtent(new Bounds().minx(-285401d).miny(22598d).maxx(595401d).maxy(903401d));

    if (map5url != null) {
      AppTreeLevelNode root =
          (AppTreeLevelNode) app.getContentRoot().getBaseLayerNodes().getFirst();
      List<String> childrenIds = new ArrayList<>(root.getChildrenIds());
      childrenIds.add("lyr:map5:map5topo");
      childrenIds.add("lyr:map5:map5topo_simple");
      childrenIds.add("lvl:luchtfoto-labels");
      root.setChildrenIds(childrenIds);
      app.getSettings()
          .putLayerSettingsItem("lyr:map5:map5topo", new AppLayerSettings().title("Map5"))
          .putLayerSettingsItem("lyr:map5:map5topo_simple", new AppLayerSettings().title("Map5 simple"));
      app.getContentRoot()
          .addBaseLayerNodesItem(new AppTreeLayerNode()
              .objectType("AppTreeLayerNode")
              .id("lyr:map5:map5topo")
              .serviceId("map5")
              .layerName("map5topo")
              .visible(false))
          .addBaseLayerNodesItem(new AppTreeLayerNode()
              .objectType("AppTreeLayerNode")
              .id("lyr:map5:map5topo_simple")
              .serviceId("map5")
              .layerName("map5topo_simple")
              .visible(false))
          .addBaseLayerNodesItem(new AppTreeLevelNode()
              .objectType("AppTreeLevelNode")
              .id("lvl:luchtfoto-labels")
              .title("Luchtfoto met labels")
              .addChildrenIdsItem("lyr:map5:luforoadslabels")
              .addChildrenIdsItem("lyr:pdok-hwh-luchtfotorgb:Actueel_orthoHR2"))
          .addBaseLayerNodesItem(new AppTreeLayerNode()
              .objectType("AppTreeLayerNode")
              .id("lyr:map5:luforoadslabels")
              .serviceId("map5")
              .layerName("luforoadslabels")
              .visible(false))
          .addBaseLayerNodesItem(new AppTreeLayerNode()
              .objectType("AppTreeLayerNode")
              .id("lyr:pdok-hwh-luchtfotorgb:Actueel_orthoHR2")
              .serviceId("pdok-hwh-luchtfotorgb")
              .layerName("Actueel_orthoHR")
              .visible(false));
    }

    applicationRepository.save(app);

    app = new Application()
        .setName("base")
        .setTitle("Service base app")
        .setCrs("EPSG:28992")
        .setAuthorizationRules(ruleAnonymousRead)
        .setContentRoot(new AppContent()
            .addBaseLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root-base-layers")
                .root(true)
                .title("Base layers")
                .childrenIds(List.of(
                    "lyr:openbasiskaart:osm", "lyr:pdok-hwh-luchtfotorgb:Actueel_orthoHR"))));
    app.getContentRoot().getBaseLayerNodes().addAll(baseNodes);
    applicationRepository.save(app);

    app = new Application()
        .setName("secured")
        .setTitle("secured app")
        .setCrs("EPSG:28992")
        .setAuthorizationRules(ruleLoggedIn)
        .setContentRoot(new AppContent()
            .addBaseLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root-base-layers")
                .root(true)
                .title("Base layers")
                .childrenIds(List.of(
                    "lyr:openbasiskaart:osm",
                    "lyr:pdok-hwh-luchtfotorgb:Actueel_orthoHR",
                    "lyr:openbasiskaart-proxied:osm")))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:openbasiskaart-proxied:osm")
                .serviceId("openbasiskaart-proxied")
                .layerName("osm")
                .visible(false))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root")
                .root(true)
                .title("Layers")
                .childrenIds(List.of(
                    "lyr:pdok-kadaster-bestuurlijkegebieden:Provinciegebied",
                    "lyr:pdok-kadaster-bestuurlijkegebieden:Gemeentegebied",
                    "lvl:proxied")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:pdok-kadaster-bestuurlijkegebieden:Gemeentegebied")
                .serviceId("pdok-kadaster-bestuurlijkegebieden")
                .layerName("Gemeentegebied")
                .visible(true))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:pdok-kadaster-bestuurlijkegebieden:Provinciegebied")
                .serviceId("pdok-kadaster-bestuurlijkegebieden")
                .layerName("Provinciegebied")
                .visible(false))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("lvl:proxied")
                .title("Proxied")
                .childrenIds(List.of(
                    "lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel",
                    "lyr:geoserver-secured:secured:kast")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel")
                .serviceId("snapshot-geoserver-proxied")
                .layerName("postgis:begroeidterreindeel")
                .visible(false))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:geoserver-secured:secured:kast")
                .serviceId("geoserver-secured")
                .layerName("secured:kast")
                .visible(false)))
        .setSettings(
            new AppSettings()
                .putLayerSettingsItem(
                    "lyr:openbasiskaart-proxied:osm",
                    new AppLayerSettings().title("Openbasiskaart (proxied)"))
                .putLayerSettingsItem(
                    "lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel",
                    new AppLayerSettings()
                        .description("This layer should render using purple polygons")
                        .selectedStyles(
                            List.of(
                                new WMSStyle()
                                    .name("purple_polygon")
                                    .title("purple_polygon")
                                    .abstractText(null)
                                    .legendUrl(
                                        URI.create(
                                            "https://snapshot.tailormap.nl/geoserver/ows?service=WMS&version=1.3.0&request=GetLegendGraphic&format=image%2Fpng&width=20&height=20&layer=test%3Apostgis_begroeidterreindeel&style=purple_polygon"))))));

    app.getContentRoot().getBaseLayerNodes().addAll(baseNodes);
    applicationRepository.save(app);

    app = new Application()
        .setName("secured-auth")
        .setTitle("secured (with authorizations)")
        .setCrs("EPSG:28992")
        .setAuthorizationRules(List.of(
            new AuthorizationRule()
                .groupName("test-foo")
                .decisions(Map.of(ACCESS_TYPE_VIEW, AuthorizationRuleDecision.ALLOW)),
            new AuthorizationRule()
                .groupName("test-bar")
                .decisions(Map.of(ACCESS_TYPE_VIEW, AuthorizationRuleDecision.ALLOW))))
        .setContentRoot(new AppContent()
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root")
                .root(true)
                .title("Layers")
                .childrenIds(List.of("lvl:needs-auth", "lvl:public")))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("lvl:public")
                .title("Public")
                .childrenIds(List.of("lyr:snapshot-geoserver:BGT")))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("lvl:needs-auth")
                .title("Needs auth")
                .childrenIds(List.of(
                    "lyr:filtered-snapshot-geoserver:BGT",
                    "lyr:filtered-snapshot-geoserver:postgis:begroeidterreindeel")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:filtered-snapshot-geoserver:BGT")
                .serviceId("filtered-snapshot-geoserver")
                .layerName("BGT")
                .visible(true))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:filtered-snapshot-geoserver:postgis:begroeidterreindeel")
                .serviceId("filtered-snapshot-geoserver")
                .layerName("postgis:begroeidterreindeel")
                .visible(true))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:BGT")
                .serviceId("snapshot-geoserver")
                .layerName("BGT")
                .visible(true)));

    applicationRepository.save(app);

    app = new Application()
        .setName("austria")
        .setCrs("EPSG:3857")
        .setAuthorizationRules(ruleAnonymousRead)
        .setTitle("Austria")
        .setInitialExtent(
            new Bounds().minx(987982d).miny(5799551d).maxx(1963423d).maxy(6320708d))
        .setMaxExtent(
            new Bounds().minx(206516d).miny(5095461d).maxx(3146930d).maxy(7096232d))
        .setContentRoot(new AppContent()
            .addBaseLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root-base-layers")
                .root(true)
                .title("Base layers")
                .childrenIds(List.of(
                    "lyr:at-basemap:geolandbasemap",
                    "lyr:at-basemap:orthofoto",
                    "lvl:orthofoto-labels",
                    "lyr:osm:xyz")))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:at-basemap:geolandbasemap")
                .serviceId("at-basemap")
                .layerName("geolandbasemap")
                .visible(true))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:at-basemap:orthofoto")
                .serviceId("at-basemap")
                .layerName("bmaporthofoto30cm")
                .visible(false))
            .addBaseLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("lvl:orthofoto-labels")
                .title("Orthophoto with labels")
                .childrenIds(List.of("lyr:at-basemap:bmapoverlay", "lyr:at-basemap:orthofoto_2")))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:at-basemap:bmapoverlay")
                .serviceId("at-basemap")
                .layerName("bmapoverlay")
                .visible(false))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:at-basemap:orthofoto_2")
                .serviceId("at-basemap")
                .layerName("bmaporthofoto30cm")
                .visible(false))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:osm:xyz")
                .serviceId("osm")
                .layerName("xyz")
                .visible(false)));

    applicationRepository.save(app);

    app = new Application()
        .setName("3d_utrecht")
        .setCrs("EPSG:3857")
        .setAuthorizationRules(ruleLoggedIn)
        .setTitle("3D Utrecht")
        .setInitialExtent(
            new Bounds().minx(558390d).miny(6818485d).maxx(566751d).maxy(6824036d))
        .setMaxExtent(
            new Bounds().minx(91467d).miny(6496479d).maxx(1037043d).maxy(7147453d))
        .setSettings(new AppSettings().uiSettings(new AppUiSettings().enable3D(true)))
        .setContentRoot(new AppContent()
            .addBaseLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root-base-layers")
                .root(true)
                .title("Base layers")
                .childrenIds(List.of("lyr:pdok-hwh-luchtfotorgb:Actueel_orthoHR", "lyr:osm:xyz")))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:pdok-hwh-luchtfotorgb:Actueel_orthoHR")
                .serviceId("pdok-hwh-luchtfotorgb")
                .layerName("Actueel_orthoHR")
                .visible(true))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:osm:xyz")
                .serviceId("osm")
                .layerName("xyz")
                .visible(false))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root")
                .root(true)
                .title("Layers")
                .childrenIds(List.of(
                    "lyr:3dbag_utrecht:tiles3d",
                    "lyr:snapshot-geoserver:postgis:begroeidterreindeel",
                    "lyr:3d_basisvoorziening_gebouwen_proxy:tiles3d",
                    "lyr:3d_utrecht_proxied_auth:tiles3d")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:3dbag_utrecht:tiles3d")
                .serviceId("3dbag_utrecht")
                .layerName("tiles3d")
                .visible(true))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:3d_basisvoorziening_gebouwen_proxy:tiles3d")
                .serviceId("3d_basisvoorziening_gebouwen_proxy")
                .layerName("tiles3d")
                .visible(false))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:3d_utrecht_proxied_auth:tiles3d")
                .serviceId("3d_utrecht_proxied_auth")
                .layerName("tiles3d")
                .visible(false))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:postgis:begroeidterreindeel")
                .serviceId("snapshot-geoserver")
                .layerName("postgis:begroeidterreindeel")
                .visible(true))
            .addTerrainLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root-terrain-layers")
                .root(true)
                .title("Terrain Layers")
                .childrenIds(List.of("lyr:ahn_terrain_model:quantizedmesh")))
            .addTerrainLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:ahn_terrain_model:quantizedmesh")
                .serviceId("ahn_terrain_model")
                .layerName("quantizedmesh")
                .visible(false)));

    applicationRepository.save(app);

    app = new Application()
        .setName("public-with-auth")
        .setTitle("Public app with one restricted layer in a group")
        .setCrs("EPSG:28992")
        .setAuthorizationRules(ruleAnonymousRead)
        .setInitialExtent(
            new Bounds().minx(130011d).miny(458031d).maxx(132703d).maxy(459995d))
        .setMaxExtent(
            new Bounds().minx(-285401d).miny(22598d).maxx(595401d).maxy(903401d))
        .setStyling(new AppStyling().logo(logo.getId().toString()))
        .setContentRoot(new AppContent()
            .addBaseLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root")
                .root(true)
                .title("Basemaps")
                .childrenIds(List.of("lyr:openbasiskaart:osm")))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:openbasiskaart:osm")
                .serviceId("openbasiskaart")
                .layerName("osm")
                .visible(true))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root")
                .root(true)
                .title("Application layers")
                .childrenIds(List.of(
                    "lyr:snapshot-geoserver:postgis:kadastraal_perceel", "xpfhl34VmghkU12nP9Jer")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:postgis:kadastraal_perceel")
                .serviceId("snapshot-geoserver")
                .layerName("postgis:kadastraal_perceel")
                .visible(true))
            .addLayerNodesItem(new AppTreeLevelNode()
                .id("xpfhl34VmghkU12nP9Jer")
                .root(false)
                .title("restricted")
                .objectType("AppTreeLevelNode")
                .childrenIds(List.of("lyr:filtered-snapshot-geoserver:postgis:begroeidterreindeel")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:filtered-snapshot-geoserver:postgis:begroeidterreindeel")
                .visible(true)
                .serviceId("filtered-snapshot-geoserver")
                .layerName("postgis:begroeidterreindeel")))
        .setSettings(new AppSettings());

    applicationRepository.save(app);

    app = new Application()
        .setName("europe")
        .setTitle("Europe")
        .setCrs("EPSG:3034")
        .setInitialExtent(new Bounds()
            .minx(3382571d)
            .miny(2444542d)
            .maxx(4347779d)
            .maxy(3270576d))
        .setMaxExtent(new Bounds()
            .minx(-587060d)
            .miny(-207470d)
            .maxx(7600887d)
            .maxy(6860717d))
        .setAuthorizationRules(ruleAnonymousRead)
        .setAdminComments("Europe app with EPSG:3034 CRS")
        .setApplicationType(ApplicationType.APPLICATION)
        .setSettings(
            new AppSettings()
                .putLayerSettingsItem(
                    "lyr:snapshot-geoserver:postgis:osm_polygon",
                    new AppLayerSettings()
                        .description("OpenStreetMap polygon data in EPSG:3857")
                        .opacity(60)
                        .editable(true)
                        .title("OSM Polygon (EPSG:3857)")
                        .attribution(
                            "© [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors")))
        .setContentRoot(new AppContent()
            .addBaseLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root-base-layers")
                .root(true)
                .title("Base layers")
                .childrenIds(List.of("lyr:omniscale:world")))
            .addBaseLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:omniscale:world")
                .serviceId("omniscale")
                .layerName("world")
                .visible(true))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root")
                .root(true)
                .title("Application layers")
                .childrenIds(List.of(
                    "lyr:snapshot-geoserver:postgis:osm_polygon",
                    "lyr:bgr-boden-bodengefaehrdungen:0",
                    "lyr:bgr-boden-bodengefaehrdungen:1",
                    "lyr:bgr-boden-bodengefaehrdungen:2",
                    "lyr:bgr-boden-bodengefaehrdungen:3",
                    "lyr:bgr-boden-bodengefaehrdungen:4",
                    "lyr:bgr-boden-bodengefaehrdungen:5")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:postgis:osm_polygon")
                .serviceId("snapshot-geoserver")
                .layerName("postgis:osm_polygon")
                .visible(true))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:bgr-boden-bodengefaehrdungen:0")
                .visible(true)
                .serviceId("bgr-boden-bodengefaehrdungen")
                .layerName("0"))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:bgr-boden-bodengefaehrdungen:1")
                .visible(false)
                .serviceId("bgr-boden-bodengefaehrdungen")
                .layerName("1"))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:bgr-boden-bodengefaehrdungen:2")
                .visible(false)
                .serviceId("bgr-boden-bodengefaehrdungen")
                .layerName("2"))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:bgr-boden-bodengefaehrdungen:3")
                .visible(false)
                .serviceId("bgr-boden-bodengefaehrdungen")
                .layerName("3"))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:bgr-boden-bodengefaehrdungen:4")
                .visible(false)
                .serviceId("bgr-boden-bodengefaehrdungen")
                .layerName("4"))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:bgr-boden-bodengefaehrdungen:5")
                .visible(false)
                .serviceId("bgr-boden-bodengefaehrdungen")
                .layerName("5")));

    applicationRepository.save(app);

    // For testing edit forms. Added last, so the ids of the other apps stay the same.
    app = new Application()
        .setName("forms")
        .setTitle("Edit forms")
        .setCrs("EPSG:28992")
        .setAuthorizationRules(ruleAnonymousRead)
        .setInitialExtent(
            new Bounds().minx(132700d).miny(457500d).maxx(133250d).maxy(457950d))
        .setMaxExtent(
            new Bounds().minx(-285401d).miny(22598d).maxx(595401d).maxy(903401d))
        .setContentRoot(new AppContent()
            .addBaseLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root-base-layers")
                .root(true)
                .title("Base layers")
                .childrenIds(
                    List.of("lyr:openbasiskaart:osm", "lyr:pdok-hwh-luchtfotorgb:Actueel_orthoHR")))
            .addLayerNodesItem(new AppTreeLevelNode()
                .objectType("AppTreeLevelNode")
                .id("root")
                .root(true)
                .title("Application layers")
                .childrenIds(List.of("lyr:snapshot-geoserver:postgis:observation")))
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:snapshot-geoserver:postgis:observation")
                .serviceId("snapshot-geoserver")
                .layerName("postgis:observation")
                .visible(true)))
        .setComponents(List.of(new Component().type("EDIT").config(new ComponentConfig().enabled(true))))
        .setSettings(new AppSettings()
            .putLayerSettingsItem(
                "lyr:snapshot-geoserver:postgis:observation",
                new AppLayerSettings().title("Observations").editable(true)));
    app.getContentRoot().getBaseLayerNodes().addAll(baseNodes);
    applicationRepository.save(app);

    Configuration config = new Configuration();
    config.setKey(Configuration.DEFAULT_APP);
    config.setValue("default");
    configurationRepository.save(config);
    config = new Configuration();
    config.setKey(Configuration.DEFAULT_BASE_APP);
    config.setValue("base");
    configurationRepository.save(config);
  }

  private void createConfigurationTestData() throws JacksonException {
    JsonMapper jsonMapper = new JsonMapper();
    Configuration config = new Configuration();
    config.setKey("test");
    config.setAvailableForViewer(true);
    config.setValue("test value");
    config.setJsonValue(jsonMapper.readTree("{ \"someProperty\": 1, \"nestedObject\": { \"num\": 42 } }"));
    configurationRepository.save(config);

    config = configurationRepository
        .findByKey(Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS)
        .orElse(new Configuration());
    config.setAvailableForViewer(true);
    config.setValue(null);
    List<Map<String, Object>> crsList = List.of(
        Map.of(
            "code",
            "EPSG:3857",
            "name",
            "WGS 84 / Pseudo-Mercator",
            "type",
            "projected",
            "unit",
            "m",
            "areaOfUse",
            "World between 85.06°S and 85.06°N.",
            "bounds",
            Map.of(
                "minx", -20037508,
                "miny", -20048966,
                "maxx", 20037508,
                "maxy", 20048966)),
        Map.of(
            "code",
            "EPSG:3034",
            "name",
            "ETRS89-extended / LCC Europe",
            "type",
            "projected",
            "unit",
            "m",
            "areaOfUse",
            "Europe - European Union (EU) countries and candidates. Europe - onshore and offshore: Albania; Andorra; Austria; Belgium; Bosnia and Herzegovina; Bulgaria; Croatia; Cyprus; Czechia; Denmark; Estonia; Faroe Islands; Finland; France; Germany; Gibraltar; Greece; Hungary; Iceland; Ireland; Italy; Kosovo; Latvia; Liechtenstein; Lithuania; Luxembourg; Malta; Monaco; Montenegro; Netherlands; North Macedonia; Norway including Svalbard and Jan Mayen; Poland; Portugal including Madeira and Azores; Romania; San Marino; Serbia; Slovakia; Slovenia; Spain including Canary Islands; Sweden; Switzerland; Türkiye (Turkey); United Kingdom (UK) including Channel Islands and Isle of Man; Vatican City State.",
            "bounds",
            Map.of(
                "maxx",
                7600887.12868903,
                "maxy",
                6860717.592827123,
                "minx",
                -587060.1593063148,
                "miny",
                -207470.41144626169)),
        Map.of(
            "code",
            "EPSG:28992",
            "name",
            "Amersfoort / RD New",
            "type",
            "projected",
            "unit",
            "m",
            "areaOfUse",
            "Netherlands - onshore, including Waddenzee, Dutch Wadden Islands and 12-mile offshore coastal zone.",
            "bounds",
            Map.of(
                "minx", 635,
                "miny", 306595,
                "maxx", 284300,
                "maxy", 636982)));
    config.setJsonValue(jsonMapper.valueToTree(crsList));
    configurationRepository.save(config);
  }

  @Transactional
  public void createSolrIndex() throws Exception {
    if (connectToSpatialDbs) {
      // flush() the repo because we need to make sure feature type testdata is fully stored
      // before creating the Solr index (which requires access to the feature type settings)
      featureSourceRepository.flush();

      logger.info("Creating Solr index");
      @SuppressWarnings("PMD.AvoidUsingHardCodedIP")
      final String solrUrl = "http://" + (connectToSpatialDbsAtLocalhost ? "127.0.0.1" : "solr") + ":8983/solr/";
      this.solrService.setSolrUrl(solrUrl);
      SolrHelper solrHelper = new SolrHelper(this.solrService.getSolrClientForIndexing())
          .withBatchSize(solrBatchSize)
          .withGeometryValidationRule(solrGeometryValidationRule);
      GeoService geoService =
          geoServiceRepository.findById("snapshot-geoserver").orElseThrow();
      Application defaultApp = applicationRepository.findByName("default");

      TMFeatureType begroeidterreindeelFT = geoService.findFeatureTypeForLayer(
          geoService.findLayer("postgis:begroeidterreindeel"), featureSourceRepository);

      TMFeatureType wegdeelFT = geoService.findFeatureTypeForLayer(
          geoService.findLayer("sqlserver:wegdeel"), featureSourceRepository);

      TMFeatureType kadastraalPerceelFT = geoService.findFeatureTypeForLayer(
          geoService.findLayer("postgis:kadastraal_perceel"), featureSourceRepository);

      try (solrHelper) {
        SearchIndex begroeidterreindeelIndex = null;
        if (begroeidterreindeelFT != null) {
          begroeidterreindeelIndex = new SearchIndex()
              .setName("Begroeidterreindeel")
              .setFeatureTypeId(begroeidterreindeelFT.getId())
              .setSearchFieldsUsed(List.of("class", "plus_fysiekvoorkomen", "bronhouder"))
              .setSearchDisplayFieldsUsed(List.of("class", "plus_fysiekvoorkomen"));
          begroeidterreindeelIndex = searchIndexRepository.save(begroeidterreindeelIndex);
          begroeidterreindeelIndex = solrHelper.addFeatureTypeIndex(
              begroeidterreindeelIndex,
              begroeidterreindeelFT,
              featureSourceFactoryHelper,
              searchIndexRepository);
          begroeidterreindeelIndex = searchIndexRepository.save(begroeidterreindeelIndex);
        }

        SearchIndex kadastraalPerceelIndex = null;
        if (kadastraalPerceelFT != null) {
          kadastraalPerceelIndex = new SearchIndex()
              .setName("kadastraal_perceel")
              .setFeatureTypeId(kadastraalPerceelFT.getId())
              .setSearchFieldsUsed(List.of("aanduiding"))
              .setSearchDisplayFieldsUsed(List.of("aanduiding"));
          kadastraalPerceelIndex = searchIndexRepository.save(kadastraalPerceelIndex);
          kadastraalPerceelIndex = solrHelper.addFeatureTypeIndex(
              kadastraalPerceelIndex,
              kadastraalPerceelFT,
              featureSourceFactoryHelper,
              searchIndexRepository);
          kadastraalPerceelIndex = searchIndexRepository.save(kadastraalPerceelIndex);
        }

        SearchIndex wegdeelIndex = null;
        if (wegdeelFT != null) {
          wegdeelIndex = new SearchIndex()
              .setName("Wegdeel")
              .setFeatureTypeId(wegdeelFT.getId())
              .setSearchFieldsUsed(List.of(
                  "function_", "plus_fysiekvoorkomenwegdeel", "surfacematerial", "bronhouder"))
              .setSearchDisplayFieldsUsed(List.of("function_", "plus_fysiekvoorkomenwegdeel"));
          wegdeelIndex = searchIndexRepository.save(wegdeelIndex);
          wegdeelIndex = solrHelper.addFeatureTypeIndex(
              wegdeelIndex, wegdeelFT, featureSourceFactoryHelper, searchIndexRepository);
          wegdeelIndex = searchIndexRepository.save(wegdeelIndex);
        }

        featureSourceRepository
            .getByTitle("PostGIS")
            .flatMap(fs -> fs.getFeatureTypes().stream()
                .filter(ft -> ft.getName().equals("bak"))
                .findFirst())
            .ifPresent(ft -> {
              SearchIndex bak = new SearchIndex()
                  .setName("bak")
                  .setFeatureTypeId(ft.getId())
                  .setSearchFieldsUsed(List.of("gmlid", "identificatie", "plus_type"))
                  .setSearchDisplayFieldsUsed(List.of("gmlid", "plus_type", "bronhouder"));
              searchIndexRepository.save(bak);
              try {
                bak = solrHelper.addFeatureTypeIndex(
                    bak, ft, featureSourceFactoryHelper, searchIndexRepository);
                searchIndexRepository.save(bak);
              } catch (IOException | SolrServerException e) {
                throw new RuntimeException(e);
              }
            });

        // creating a solr index of config this will/should fail because there is no primary key in
        // the FT
        featureSourceRepository
            .getByTitle("PostGIS OSM")
            .flatMap(fs -> fs.getFeatureTypes().stream()
                .filter(ft -> ft.getName().equals("osm_roads"))
                .findFirst())
            .ifPresent(ft -> {
              SearchIndex osm_no_pk = new SearchIndex()
                  .setName("osm_no_pk")
                  .setFeatureTypeId(ft.getId())
                  .setSearchFieldsUsed(List.of("landuse", "osm_id", "natural", "boundary"))
                  .setSearchDisplayFieldsUsed(
                      List.of("landuse", "osm_id", "natural", "amenity", "boundary"));
              searchIndexRepository.save(osm_no_pk);
            });

        // In EPSG:3857, used in applications with another CRS
        final String osmPolygonLayerId = "lyr:snapshot-geoserver:postgis:osm_polygon";
        final Application europeApp = applicationRepository.findByName("europe");
        TMFeatureType osmPolygonFT = geoService.findFeatureTypeForLayer(
            geoService.findLayer("postgis:osm_polygon"), featureSourceRepository);
        if (osmPolygonFT != null) {
          SearchIndex osmPolygonIndex = searchIndexRepository.save(new SearchIndex()
              .setName("osm_polygon")
              .setFeatureTypeId(osmPolygonFT.getId())
              .setSearchFieldsUsed(List.of("name"))
              .setSearchDisplayFieldsUsed(List.of("name")));
          osmPolygonIndex = searchIndexRepository.save(solrHelper.addFeatureTypeIndex(
              osmPolygonIndex, osmPolygonFT, featureSourceFactoryHelper, searchIndexRepository));
          for (Application app : List.of(defaultApp, europeApp)) {
            app.getSettings()
                .getLayerSettings()
                .get(osmPolygonLayerId)
                .setSearchIndexId(osmPolygonIndex.getId());
          }
          applicationRepository.save(europeApp);
        }

        AppTreeLayerNode begroeidTerreindeelLayerNode = defaultApp
            .getAllAppTreeLayerNode()
            .filter(node -> node.getId().equals("lyr:snapshot-geoserver:postgis:begroeidterreindeel"))
            .findFirst()
            .orElse(null);

        if (begroeidTerreindeelLayerNode != null && begroeidterreindeelIndex != null) {
          defaultApp
              .getAppLayerSettings(begroeidTerreindeelLayerNode)
              .setSearchIndexId(begroeidterreindeelIndex.getId());
        }

        AppTreeLayerNode kadastraalPerceelLayerNode = defaultApp
            .getAllAppTreeLayerNode()
            .filter(node -> node.getId().equals("lyr:snapshot-geoserver:postgis:kadastraal_perceel"))
            .findFirst()
            .orElse(null);

        if (kadastraalPerceelLayerNode != null && kadastraalPerceelIndex != null) {
          defaultApp
              .getAppLayerSettings(kadastraalPerceelLayerNode)
              .setSearchIndexId(kadastraalPerceelIndex.getId());
        }

        AppTreeLayerNode wegdeel = defaultApp
            .getAllAppTreeLayerNode()
            .filter(node -> node.getId().equals("lyr:snapshot-geoserver:sqlserver:wegdeel"))
            .findFirst()
            .orElse(null);

        if (wegdeel != null && wegdeelIndex != null) {
          defaultApp.getAppLayerSettings(wegdeel).setSearchIndexId(wegdeelIndex.getId());
        }

        applicationRepository.save(defaultApp);
      }
    }
  }

  private void createSearchIndexTasks() {
    logger.info("Creating search index tasks");
    List.of("Begroeidterreindeel", "kadastraal_perceel")
        .forEach(name -> searchIndexRepository.findByName(name).ifPresent(index -> {
          index.setSchedule(new TaskSchedule()
              /* hour */
              .cronExpression("0 0 0/1 1/1 * ? *")
              // /* 15 min */
              // .cronExpression("0 0/15 * 1/1 * ? *")
              .description("Update Solr index \"" + name + "\" every hour"));
          try {
            final UUID uuid = taskManagerService.createTask(
                IndexTask.class,
                new TMJobDataMap(Map.of(
                    Task.TYPE_KEY,
                    TaskType.INDEX,
                    Task.DESCRIPTION_KEY,
                    index.getSchedule().getDescription(),
                    IndexTask.INDEX_KEY,
                    index.getId().toString(),
                    Task.PRIORITY_KEY,
                    10)),
                index.getSchedule().getCronExpression());

            index.getSchedule().setUuid(uuid);
            searchIndexRepository.save(index);

            logger.info("Created task to update Solr index with key: {}", uuid);
          } catch (SchedulerException e) {
            logger.error("Error creating scheduled solr index task", e);
          }
        }));
  }

  private void createUploads() throws IOException {
    for (int i = 0; i < 4; i++) {
      // hash b0c2a7e5059c831c289505750defcf53edac5461 will be deleted at the end of the testsuite
      uploadRepository.save(new Upload()
          .setCategory(UploadCategory.UNRESTRICTED)
          .setFilename("upload" + i + ".png")
          .setMimeType("image/png")
          .setContent(new ClassPathResource("test/upload.png").getContentAsByteArray())
          .setLastModified(OffsetDateTime.now(ZoneId.systemDefault())));
    }
  }

  private void createPages() throws IOException {
    Upload logo = new Upload()
        .setCategory(UploadCategory.PORTAL_IMAGE)
        .setFilename("gradient-portal.svg")
        .setMimeType("image/svg+xml")
        .setContent(new ClassPathResource("test/gradient-logo.svg").getContentAsByteArray())
        .setLastModified(OffsetDateTime.now(ZoneId.systemDefault()));
    uploadRepository.save(logo);

    Page loggedIn = new Page();
    loggedIn.setAuthorizationRules(ruleLoggedIn);
    loggedIn.setName("loggedIn");
    loggedIn.setType("page");
    loggedIn.setContent("About Tailormap");
    loggedIn.setContent("""
# About Tailormap
This is a page for logged in users.
""");
    pageRepository.save(loggedIn);

    Page about = new Page();
    about.setAuthorizationRules(ruleAnonymousRead);
    about.setName("about");
    about.setType("page");
    about.setContent("About Tailormap");
    about.setContent("""
# About Tailormap

This is a page about *Tailormap*. It doesn't say much yet.
""");
    pageRepository.save(about);

    Page page = new Page();
    page.setAuthorizationRules(ruleAnonymousRead);
    page.setName("home");
    page.setType("page");
    page.setTitle("Tailormap - Home");
    page.setContent("""
# Welcome to Tailormap!

This page is only visible when you implement a frontend to display pages, or get it (including a simple CMS)
from [B3Partners](https://www.b3partners.nl)!
""");
    page.setClassName(null);
    page.setTiles(List.of(
        new PageTile()
            .authorizationRules(ruleAnonymousRead)
            .id(UUID.randomUUID().toString())
            .title("Default app")
            .tileType(PageTile.TileTypeEnum.APPLICATION)
            .applicationId(Optional.ofNullable(applicationRepository.findByName("default"))
                .map(Application::getId)
                .orElse(null))
            .image(logo.getId().toString())
            .content("*Default app* tile content")
            .filterRequireAuthorization(false)
            .openInNewWindow(false),
        new PageTile()
            .authorizationRules(ruleAnonymousRead)
            .id(UUID.randomUUID().toString())
            .title("Secured app")
            .tileType(PageTile.TileTypeEnum.APPLICATION)
            .applicationId(Optional.ofNullable(applicationRepository.findByName("secured"))
                .map(Application::getId)
                .orElse(null))
            .filterRequireAuthorization(true)
            .content("Secure app, only shown if user has authorization")
            .openInNewWindow(false),
        new PageTile()
            .authorizationRules(ruleAnonymousRead)
            .id(UUID.randomUUID().toString())
            .title("Secured app (unfiltered)")
            .tileType(PageTile.TileTypeEnum.APPLICATION)
            .applicationId(Optional.ofNullable(applicationRepository.findByName("secured"))
                .map(Application::getId)
                .orElse(null))
            .filterRequireAuthorization(false)
            .content("Secure app, tile shown to everyone")
            .openInNewWindow(false),
        new PageTile()
            .authorizationRules(ruleAnonymousRead)
            .id(UUID.randomUUID().toString())
            .title("About")
            .tileType(PageTile.TileTypeEnum.PAGE)
            .pageId(about.getId())
            .openInNewWindow(false),
        new PageTile()
            .authorizationRules(ruleAnonymousRead)
            .id(UUID.randomUUID().toString())
            .title("B3Partners")
            .tileType(PageTile.TileTypeEnum.URL)
            .url("https://www.b3partners.nl/")
            .openInNewWindow(true),
        new PageTile()
            .authorizationRules(ruleLoggedIn)
            .id(UUID.randomUUID().toString())
            .title("Github repository")
            .tileType(PageTile.TileTypeEnum.URL)
            .url("https://github.com/Tailormap/tailormap-viewer")
            .openInNewWindow(true),
        new PageTile()
            .authorizationRules(ruleAnonymousRead)
            .id(UUID.randomUUID().toString())
            .tileType(PageTile.TileTypeEnum.PAGE)
            .title("Secured page")
            .pageId(loggedIn.getId())
            .filterRequireAuthorization(true)
            .openInNewWindow(true),
        new PageTile()
            .authorizationRules(ruleAnonymousRead)
            .id(UUID.randomUUID().toString())
            .tileType(PageTile.TileTypeEnum.PAGE)
            .title("Secured page (unfiltered)")
            .pageId(loggedIn.getId())
            .filterRequireAuthorization(false)
            .openInNewWindow(true)));
    pageRepository.save(page);

    Configuration c = new Configuration();
    c.setKey(HOME_PAGE);
    c.setValue(page.getId().toString());
    configurationRepository.save(c);

    List<MenuItem> globalMenuItems = List.of(
        new MenuItem().pageId(about.getId()).label("About").openInNewWindow(false),
        new MenuItem()
            .label("B3Partners website")
            .url("https://www.b3partners.nl/")
            .openInNewWindow(true)
            .exclusiveOnPageId(about.getId()));
    c = new Configuration();
    c.setKey(PORTAL_MENU);
    c.setJsonValue(new JsonMapper().valueToTree(globalMenuItems));
    configurationRepository.save(c);
  }

  private void insertTestDrawing() {
    // note that the drawing uuid is hardcoded and used in the DrawingControllerIntegrationTest
    try {
      this.jdbcClient.sql("""
INSERT INTO data.drawing (id,name,description,domain_data,created_by,created_at,updated_by,updated_at,srid,"version") VALUES
('38faa008-013e-49d4-9528-8f58c94d8791'::uuid,'Testcase','A drawing that is inserted as part of the testdata','{"items": 1, "domain": "test drawings"}','tm-admin','2025-02-27 17:53:36.095164+01','tm-admin','2025-02-27 17:54:19.384961+01',28992,1);
""").update();

      this.jdbcClient.sql("""
INSERT INTO data.drawing_feature (drawing_id,id,geometry,properties) VALUES
('38faa008-013e-49d4-9528-8f58c94d8791'::uuid, '394e0d4a-b374-4d00-94c8-1758ea70e9d9'::uuid, 'SRID=28992;POLYGON ((131982.01 458929.27, 131957.31 458755.45, 132072.39 458736.69, 132099.06 458910.51, 131982.01 458929.27))'::public.geometry, '{"type": "POLYGON", "style": {"label": "", "marker": "circle", "fillColor": "rgb(117, 117, 117)", "labelSize": 15, "labelColor": "rgb(0, 0, 0)", "markerSize": 5, "fillOpacity": 30, "strokeColor": "rgb(98, 54, 255)", "strokeWidth": 3, "strokeOpacity": 100, "markerRotation": 0, "markerFillColor": "rgb(98, 54, 255)", "labelOutlineColor": "rgb(189, 189, 189)", "markerStrokeColor": "rgb(98, 54, 255)", "markerStrokeWidth": 1}}'::jsonb),
('38faa008-013e-49d4-9528-8f58c94d8791'::uuid, '89fc320c-41a3-4635-8d98-39d822339692'::uuid, 'SRID=28992;POINT (131897.55 458971.24)'::public.geometry, '{"type": "CIRCLE", "style": {"label": "CIRCLE", "marker": "circle", "fillColor": "rgb(117, 117, 117)", "labelSize": 15, "labelColor": "rgb(0, 0, 0)", "markerSize": 5, "fillOpacity": 30, "strokeColor": "rgb(98, 54, 255)", "strokeWidth": 3, "strokeOpacity": 100, "markerRotation": 0, "markerFillColor": "rgb(98, 54, 255)", "labelOutlineColor": "rgb(189, 189, 189)", "markerStrokeColor": "rgb(98, 54, 255)", "markerStrokeWidth": 1}, "radius": 14.989999999990687}'::jsonb),
('38faa008-013e-49d4-9528-8f58c94d8791'::uuid, '5d6252cc-25b6-4a43-9053-0779b86895a7'::uuid, 'SRID=28992;LINESTRING (131920.76 458754.96, 131923.73 458783.1, 131930.15 458793.97, 131945.95 458912.98, 131967.68 458946.06)'::public.geometry, '{"type": "LINE", "style": {"label": "", "marker": "circle", "fillColor": "rgb(255, 82, 82)", "labelSize": 15, "labelColor": "rgb(0, 0, 0)", "markerSize": 5, "fillOpacity": 30, "strokeColor": "rgb(255, 82, 82)", "strokeWidth": 13, "strokeOpacity": 100, "markerRotation": 0, "markerFillColor": "rgb(98, 54, 255)", "labelOutlineColor": "rgb(189, 189, 189)", "markerStrokeColor": "rgb(98, 54, 255)", "markerStrokeWidth": 1}}'::jsonb)
""").update();
    } catch (Exception any) {
      logger.error("Error inserting test drawing in data schema, some tests may fail", any);
    }
  }

  private void insertDrawingStyle() throws IOException {
    Upload upload = new Upload()
        .setCategory(UploadCategory.DRAWING_STYLE_IMAGE)
        .setMimeType("image/svg+xml")
        .setFilename("ISO_7001_PI_PF_007.svg")
        .setContent(new ClassPathResource("test/ISO_7001_PI_PF_007.svg").getContentAsByteArray())
        .setLastModified(OffsetDateTime.now(ZoneId.systemDefault()));
    upload = uploadRepository.save(upload);
    UUID drinkwaterImageId = upload.getId();

    upload = new Upload()
        .setCategory(UploadCategory.DRAWING_STYLE_IMAGE)
        .setMimeType("image/svg+xml")
        .setFilename("lichtpunt.svg")
        .setContent(new ClassPathResource("test/lichtpunt.svg").getContentAsByteArray())
        .setLastModified(OffsetDateTime.now(ZoneId.systemDefault()));
    upload = uploadRepository.save(upload);
    UUID lichtpuntImageId = upload.getId();

    upload = new Upload()
        .setCategory(UploadCategory.DRAWING_STYLE_IMAGE)
        .setMimeType("image/svg+xml")
        .setFilename("ISO_7010_E003_-_First_aid_sign.svg")
        .setContent(new ClassPathResource("test/ISO_7010_E003_-_First_aid_sign.svg").getContentAsByteArray())
        .setLastModified(OffsetDateTime.now(ZoneId.systemDefault()));
    upload = uploadRepository.save(upload);
    UUID firstAidImageId = upload.getId();

    Properties props = new Properties();
    props.putAll(Map.of(
        "water-uuid", drinkwaterImageId.toString(),
        "lichtpunt-uuid", lichtpuntImageId.toString(),
        "first-aid-uuid", firstAidImageId.toString()));

    String drawingStyles =
        new ClassPathResource("test/object-drawing-style.json").getContentAsString(StandardCharsets.UTF_8);
    drawingStyles = new PropertyPlaceholderHelper("${", "}").replacePlaceholders(drawingStyles, props);

    // save the updated drawing style
    upload = new Upload()
        .setCategory(UploadCategory.DRAWING_STYLE)
        .setMimeType("application/json")
        .setFilename("object-drawing-style.json")
        .setContent(drawingStyles.getBytes(StandardCharsets.UTF_8))
        .setLastModified(OffsetDateTime.now(ZoneId.systemDefault()));
    uploadRepository.save(upload);
  }
}
