/*
 * Copyright (C) 2024 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.solr;

import static org.tailormap.api.scheduling.IndexTask.INDEX_KEY;
import static org.tailormap.api.util.Constants.INDEX_DISPLAY_FIELD;
import static org.tailormap.api.util.Constants.INDEX_FID_FIELD;
import static org.tailormap.api.util.Constants.INDEX_GEOM_FIELD;
import static org.tailormap.api.util.Constants.INDEX_SEARCH_FIELD;
import static org.tailormap.api.util.Constants.INDEX_SOURCE_GEOM_FIELD;
import static org.tailormap.api.util.Constants.SEARCH_ID_FIELD;
import static org.tailormap.api.util.Constants.SEARCH_LAYER;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.commons.lang3.StringUtils;
import org.apache.solr.client.solrj.RemoteSolrException;
import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.SolrRequest;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.client.solrj.request.SolrQuery;
import org.apache.solr.client.solrj.request.schema.FieldTypeDefinition;
import org.apache.solr.client.solrj.request.schema.SchemaRequest;
import org.apache.solr.client.solrj.response.QueryResponse;
import org.apache.solr.client.solrj.response.UpdateResponse;
import org.apache.solr.common.SolrDocumentList;
import org.apache.solr.common.SolrException;
import org.geotools.api.data.Query;
import org.geotools.api.data.SimpleFeatureSource;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.geometry.jts.JTS;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.tailormap.api.admin.model.SearchIndexSummary;
import org.tailormap.api.admin.model.TaskProgressEvent;
import org.tailormap.api.geotools.TransformationUtil;
import org.tailormap.api.geotools.featuresources.FeatureSourceFactoryHelper;
import org.tailormap.api.geotools.processing.GeometryProcessor;
import org.tailormap.api.geotools.wfs.WFSHitsCountUtil;
import org.tailormap.api.persistence.SearchIndex;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.persistence.helper.GeoToolsHelper;
import org.tailormap.api.repository.SearchIndexRepository;
import org.tailormap.api.scheduling.TaskType;
import org.tailormap.api.viewer.model.SearchDocument;
import org.tailormap.api.viewer.model.SearchResponse;

/**
 * Solr utility/wrapper class. This class provides methods to add or update a full-text feature type index for a layer,
 * find in the index for a layer, and clear the index for a layer. It also provides a method to close the Solr client as
 * well as automatically closing the client when used in a try-with-resources.
 */
public class SolrHelper implements AutoCloseable {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  /** The Solr field type name for geometry fields: {@value #SOLR_SPATIAL_FIELDNAME}. */
  private static final String SOLR_SPATIAL_FIELDNAME = "tm_geometry_geodetic";

  /** The planar field type that was used before, its presence means that the schema is outdated. */
  private static final String SOLR_OUTDATED_SPATIAL_FIELDNAME = "tm_geometry_rpt";

  /** Bounds of the coordinates that Solr accepts for {@link #SOLR_SPATIAL_FIELDNAME}. */
  private static final Envelope WGS84_BOUNDS = new Envelope(-180, 180, -90, 90);

  /** Index tasks can run at the same time, only one of them must create the schema. */
  private static final Object SCHEMA_LOCK = new Object();

  private final SolrClient solrClient;

  /** The Solr search field definitions for Tailormap. */
  private static final List<Map<String, Object>> SOLR_SEARCH_FIELDS = List.of(
      Map.of(
          "name", SEARCH_LAYER,
          "type", "string",
          "indexed", true,
          "stored", true,
          "multiValued", false,
          "required", true,
          "uninvertible", false),
      Map.of("name", INDEX_GEOM_FIELD, "type", SOLR_SPATIAL_FIELDNAME, "indexed", true, "stored", false),
      storedOnlyStringField(INDEX_SOURCE_GEOM_FIELD),
      storedOnlyStringField(INDEX_FID_FIELD),
      Map.of(
          "name", INDEX_SEARCH_FIELD,
          "type", "text_general",
          "indexed", true,
          "stored", true,
          "multiValued", true,
          "required", true,
          "uninvertible", false),
      Map.of(
          "name", INDEX_DISPLAY_FIELD,
          "type", "text_general",
          "indexed", false,
          "stored", true,
          "multiValued", true,
          "required", true,
          "uninvertible", false));

  private int solrQueryTimeout = 7000;
  private int solrBatchSize = 1000;
  private String solrGeometryValidationRule = "repairBuffer0";

  /**
   * Create a configured {@code SolrHelper} object.
   *
   * @param solrClient the Solr client, this will be closed when this class is closed
   */
  public SolrHelper(@NotNull SolrClient solrClient) {
    this.solrClient = solrClient;
  }

  /**
   * Configure this {@code SolrHelper} with a query timeout .
   *
   * @param solrQueryTimeout the query timeout in seconds
   */
  public SolrHelper withQueryTimeout(
      @Positive(message = "Must use a positive integer for query timeout") int solrQueryTimeout) {
    this.solrQueryTimeout = solrQueryTimeout * 1000;
    return this;
  }

  /**
   * Configure this {@code SolrHelper} with a batch size for submitting documents to the Solr instance.
   *
   * @param solrBatchSize the batch size for indexing, must be greater than 0
   */
  public SolrHelper withBatchSize(@Positive(message = "Must use a positive integer for batching") int solrBatchSize) {
    this.solrBatchSize = solrBatchSize;
    return this;
  }

  /**
   * Configure this {@code SolrHelper} to create a geometry field in Solr using the specified validation rule.
   *
   * @see <a
   *     href="https://locationtech.github.io/spatial4j/apidocs/org/locationtech/spatial4j/context/jts/ValidationRule.html">ValidationRule</a>
   * @param solrGeometryValidationRule any of {@code "error", "none", "repairBuffer0", "repairConvexHull"}
   */
  public SolrHelper withGeometryValidationRule(@NonNull String solrGeometryValidationRule) {
    if (List.of("error", "none", "repairBuffer0", "repairConvexHull").contains(solrGeometryValidationRule)) {
      logger.trace("Setting geometry validation rule for Solr geometry field to {}", solrGeometryValidationRule);
      this.solrGeometryValidationRule = solrGeometryValidationRule;
    }
    return this;
  }

  /**
   * Add or update a feature type index for a layer.
   *
   * @param searchIndex the search index config
   * @param tmFeatureType the feature type
   * @param featureSourceFactoryHelper the feature source factory helper
   * @param searchIndexRepository the search index repository, so we can save the {@code searchIndex}
   * @throws IOException if an I/O error occurs
   * @throws SolrServerException if a Solr error occurs
   * @return the possibly updated {@code searchIndex} object
   */
  @SuppressWarnings("FromTemporalAccessor")
  public SearchIndex addFeatureTypeIndex(
      @NotNull SearchIndex searchIndex,
      @NotNull TMFeatureType tmFeatureType,
      @NotNull FeatureSourceFactoryHelper featureSourceFactoryHelper,
      @NotNull SearchIndexRepository searchIndexRepository)
      throws IOException, SolrServerException {
    // use a dummy/logging listener when not given
    Consumer<TaskProgressEvent> progressListener = (event) -> logger.debug("Progress event: {}", event);

    return this.addFeatureTypeIndex(
        searchIndex, tmFeatureType, featureSourceFactoryHelper, searchIndexRepository, progressListener, null);
  }

  /**
   * Add or update a feature type index for a layer.
   *
   * @param searchIndex the search index config
   * @param tmFeatureType the feature type
   * @param featureSourceFactoryHelper the feature source factory helper
   * @param searchIndexRepository the search index repository, so we can save the {@code searchIndex}
   * @param progressListener the progress listener callback
   * @param taskUuid the task UUID, when {@code null} we will attempt to use the UUID from the
   *     {@code searchIndex#getSchedule()}
   * @throws IOException if an I/O error occurs
   * @throws SolrServerException if a Solr error occurs or when the Solr schema is outdated
   * @return the possibly updated {@code searchIndex} object
   */
  @SuppressWarnings("FromTemporalAccessor")
  public SearchIndex addFeatureTypeIndex(
      @NotNull SearchIndex searchIndex,
      @NotNull TMFeatureType tmFeatureType,
      @NotNull FeatureSourceFactoryHelper featureSourceFactoryHelper,
      @NotNull SearchIndexRepository searchIndexRepository,
      @NotNull Consumer<TaskProgressEvent> progressListener,
      @Nullable UUID taskUuid)
      throws IOException, SolrServerException {

    createSchemaIfNotExists();

    final Instant startedAt = Instant.now();
    final OffsetDateTime startedAtOffset =
        startedAt.atOffset(ZoneId.systemDefault().getRules().getOffset(startedAt));

    if (null == taskUuid && null != searchIndex.getSchedule()) {
      // this can be the case when this method is called directly such as when creating
      // the test data. This in itself is not a big problem; it just means that the uuid
      // in any progress events will be null (for that call).
      taskUuid = searchIndex.getSchedule().getUuid();
    }

    SearchIndexSummary summary =
        new SearchIndexSummary().startedAt(startedAtOffset).total(0).duration(0.0);

    if (null == searchIndex.getSearchFieldsUsed()) {
      logger.warn(
          "No search fields configured for search index: {}, skipping index {}.",
          tmFeatureType.getName(),
          searchIndex.getName());
      return searchIndexRepository.save(searchIndex
          .setStatus(SearchIndex.Status.ERROR)
          .setSummary(summary.errorMessage("No search fields configured")));
    }

    TaskProgressEvent taskProgressEvent = new TaskProgressEvent()
        .type(TaskType.INDEX.getValue())
        .uuid(taskUuid)
        .startedAt(startedAtOffset)
        .progress(0)
        .taskData(Map.of(INDEX_KEY, searchIndex.getId()));
    progressListener.accept(taskProgressEvent);

    // set fields while filtering out hidden fields
    List<String> searchFields = searchIndex.getSearchFieldsUsed().stream()
        .filter(s -> !tmFeatureType.getSettings().getHideAttributes().contains(s))
        .toList();
    List<String> displayFields = searchIndex.getSearchDisplayFieldsUsed().stream()
        .filter(s -> !tmFeatureType.getSettings().getHideAttributes().contains(s))
        .toList();

    if (searchFields.isEmpty()) {
      logger.warn(
          "No valid search fields configured for feature type: {}, skipping index {}.",
          tmFeatureType.getName(),
          searchIndex.getName());
      return searchIndexRepository.save(searchIndex
          .setStatus(SearchIndex.Status.ERROR)
          .setSummary(summary.errorMessage("No search fields configured")));
    }

    // add search and display properties to query
    Set<String> propertyNames = new HashSet<>();

    // always try to add primary key and default geometry to geotools query
    if (null == tmFeatureType.getPrimaryKeyAttribute()) {
      logger.error(
          "No primary key attribute configured for feature type: {}, skipping index {}.",
          tmFeatureType.getName(),
          searchIndex.getName());
      return searchIndexRepository.save(searchIndex
          .setStatus(SearchIndex.Status.ERROR)
          .setSummary(summary.errorMessage("No primary key attribute configured")));
    }
    propertyNames.add(tmFeatureType.getPrimaryKeyAttribute());
    if (null == tmFeatureType.getDefaultGeometryAttribute()) {
      logger.error(
          "No default geometry attribute configured for feature type: {}, skipping index {}.",
          tmFeatureType.getName(),
          searchIndex.getName());
      return searchIndexRepository.save(searchIndex
          .setStatus(SearchIndex.Status.ERROR)
          .setSummary(summary.errorMessage("No default geometry attribute configured")));
    }
    propertyNames.add(tmFeatureType.getDefaultGeometryAttribute());
    propertyNames.addAll(searchFields);

    if (!displayFields.isEmpty()) {
      propertyNames.addAll(displayFields);
    }

    clearIndexForLayer(searchIndex.getId());

    logger.info("Indexing started for index: {}, feature type: {}", searchIndex.getName(), tmFeatureType.getName());
    searchIndex = searchIndexRepository.save(searchIndex.setStatus(SearchIndex.Status.INDEXING));

    // null if unknown
    final Integer total;
    List<FeatureIndexingDocument> docsBatch = new ArrayList<>(solrBatchSize);
    UpdateResponse updateResponse;
    int indexCounter = 0;
    int indexSkippedCounter = 0;
    int withoutWgs84GeometryCounter = 0;

    // collect features to index
    SimpleFeatureSource fs = featureSourceFactoryHelper.openGeoToolsFeatureSource(tmFeatureType);
    // dispose the datastore on any return or exception after it has been opened
    try {
      Query q = new Query(fs.getName().toString());
      // filter out any hidden properties (there should be none though)
      tmFeatureType.getSettings().getHideAttributes().forEach(propertyNames::remove);
      if (propertyNames.isEmpty()) {
        logger.warn(
            "No valid properties to index for feature type: {}, skipping index {}.",
            tmFeatureType.getName(),
            searchIndex.getName());
        return searchIndexRepository.save(searchIndex
            .setStatus(SearchIndex.Status.ERROR)
            .setSummary(summary.errorMessage(
                "No valid properties to index. Check if any properties are hidden.")));
      }
      q.setPropertyNames(List.copyOf(propertyNames));
      q.setStartIndex(0);
      // TODO: make maxFeatures configurable?
      // q.setMaxFeatures(Integer.MAX_VALUE);
      logger.trace("Indexing query: {}", q);
      SimpleFeatureCollection simpleFeatureCollection = fs.getFeatures(q);
      int count = WFSHitsCountUtil.getCount(fs, q);
      total = count >= 0 ? count : null;
      // TODO this does not currently batch/page the feature source query, this doesn't seem to be an
      //   issue for now but could be if the feature source is very, very large or slow
      try (SimpleFeatureIterator iterator = simpleFeatureCollection.features()) {
        searchIndex.setSourceCrs(
            GeoToolsHelper.crsToString(fs.getSchema().getCoordinateReferenceSystem()));
        final MathTransform toWgs84 = getTransformationToWgs84(searchIndex);
        while (iterator.hasNext()) {
          indexCounter++;
          SimpleFeature feature = iterator.next();
          // note that this will create a unique document
          FeatureIndexingDocument doc = new FeatureIndexingDocument(feature.getID(), searchIndex.getId());
          List<String> searchValues = new ArrayList<>();
          List<String> displayValues = new ArrayList<>();
          propertyNames.forEach(propertyName -> {
            Object value = feature.getAttribute(propertyName);
            if (value != null) {
              if (value instanceof Geometry
                  && propertyName.equals(tmFeatureType.getDefaultGeometryAttribute())) {
                // We could use GeoJSON, but WKT is more compact and that would also incur a
                // change to the API
                doc.setSourceGeometry(GeometryProcessor.processGeometry(value, true, true, null));
              } else {
                if (searchFields.contains(propertyName)) {
                  searchValues.add(value.toString());
                }
                if (displayFields.contains(propertyName)) {
                  displayValues.add(value.toString());
                }
              }
            }
          });
          if (searchValues.isEmpty() || displayValues.isEmpty()) {
            // this is a record/document that can either not be found or not be displayed
            logger.trace(
                "No search or display values found for feature: {} in feature type: {}, skipped for indexing",
                feature.getID(),
                tmFeatureType.getName());
            indexSkippedCounter++;
          } else if (doc.getSourceGeometry() == null
              || doc.getSourceGeometry().matches("^[A-Z]+\\s*EMPTY\\s*$")) {
            logger.trace(
                "No or empty geometry found for feature: {} in feature type: {}, skipped for indexing",
                feature.getID(),
                tmFeatureType.getName());
            indexSkippedCounter++;
          } else {
            doc.setSearchFields(searchValues.toArray(new String[0]));
            doc.setDisplayFields(displayValues.toArray(new String[0]));
            doc.setGeometry(toWgs84Wkt(doc.getSourceGeometry(), toWgs84));
            if (doc.getGeometry() == null) {
              logger.trace("No valid WGS 84 geometry for feature: {}", feature.getID());
              withoutWgs84GeometryCounter++;
            }
            docsBatch.add(doc);
          }

          if (indexCounter % solrBatchSize == 0) {
            // Solr rejects an update without documents, when all features of the batch are skipped
            if (!docsBatch.isEmpty()) {
              updateResponse = solrClient.addBeans(docsBatch, solrQueryTimeout);
              logger.info(
                  "Added {} documents of {} to index, result status: {}",
                  indexCounter - indexSkippedCounter,
                  total,
                  updateResponse.getStatus());
            }
            progressListener.accept(
                taskProgressEvent.total(total).progress((indexCounter - indexSkippedCounter)));
            docsBatch.clear();
          }
        }
      }
    } finally {
      if (fs.getDataStore() != null) fs.getDataStore().dispose();
    }

    if (!docsBatch.isEmpty()) {
      solrClient.addBeans(docsBatch, solrQueryTimeout);
      logger.info("Added last {} documents of {} to index", docsBatch.size(), total);
      progressListener.accept(taskProgressEvent
          .progress((indexCounter - indexSkippedCounter))
          .total(total));
    }
    final Instant finishedAt = Instant.now();
    final OffsetDateTime finishedAtOffset =
        finishedAt.atOffset(ZoneId.systemDefault().getRules().getOffset(finishedAt));
    Duration processTime = Duration.between(startedAt, finishedAt).abs();
    logger.info(
        "Indexing finished for index: {}, feature type: {} at {} in {}",
        searchIndex.getName(),
        tmFeatureType.getName(),
        finishedAtOffset,
        processTime);
    updateResponse = this.solrClient.commit();
    logger.trace("Update response commit status: {}", updateResponse.getStatus());

    if (indexSkippedCounter > 0) {
      logger.warn(
          "{} features were skipped because no search or display values were found.", indexSkippedCounter);
    }
    if (withoutWgs84GeometryCounter > 0) {
      logger.warn(
          "{} features of index {} have no valid WGS 84 geometry and can only be found by text, not by distance.",
          withoutWgs84GeometryCounter,
          searchIndex.getName());
    }

    return searchIndexRepository.save(searchIndex
        .setLastIndexed(finishedAtOffset)
        .setStatus(SearchIndex.Status.INDEXED)
        .setSummary(summary.total(total != null ? total : indexCounter)
            .skippedCounter(indexSkippedCounter)
            .duration(BigDecimal.valueOf(processTime.getSeconds())
                .add(BigDecimal.valueOf(processTime.getNano(), 9))
                .doubleValue())
            .errorMessage(null)));
  }

  /** @return the transformation, or {@code null} when the source CRS is unknown or can't be transformed */
  @Nullable private static MathTransform getTransformationToWgs84(SearchIndex searchIndex) {
    if (searchIndex.getSourceCrs() == null) {
      return null;
    }
    try {
      return TransformationUtil.getTransformationToWgs84(searchIndex.getSourceCrs());
    } catch (FactoryException e) {
      logger.error(
          "Could not create transformation from {} to WGS 84 for index {}",
          searchIndex.getSourceCrs(),
          searchIndex.getName(),
          e);
      return null;
    }
  }

  /**
   * Transform a geometry to WGS 84. Solr rejects a complete batch of documents when one has coordinates out of
   * bounds.
   *
   * @return WKT, or {@code null} when the geometry can't be transformed or is out of bounds
   */
  @Nullable static String toWgs84Wkt(@NonNull String sourceWkt, @Nullable MathTransform toWgs84) {
    final Geometry sourceGeometry = GeometryProcessor.wktToGeometry(sourceWkt);
    if (toWgs84 == null || sourceGeometry == null) {
      return null;
    }
    try {
      final Geometry geometry = JTS.transform(sourceGeometry, toWgs84);
      // Check each coordinate, because an envelope ignores NaN
      return Arrays.stream(geometry.getCoordinates()).allMatch(WGS84_BOUNDS::contains)
          ? GeometryProcessor.geometryToWKT(geometry)
          : null;
    } catch (TransformException e) {
      logger.trace("Could not transform geometry to WGS 84", e);
      return null;
    }
  }

  /**
   * Transform a search point to WGS 84.
   *
   * @param point the point in the application CRS, in (x y) format
   * @throws SolrException when the point is not valid or can't be transformed
   */
  private static String toWgs84Point(String point, String applicationCrs) throws SolrException {
    final String[] xy = StringUtils.split(point);
    if (xy.length == 2) {
      try {
        final Coordinate coordinate = JTS.transform(
            new Coordinate(Double.parseDouble(xy[0]), Double.parseDouble(xy[1])),
            null,
            TransformationUtil.getTransformationToWgs84(applicationCrs));
        if (WGS84_BOUNDS.contains(coordinate)) {
          return coordinate.x + " " + coordinate.y;
        }
      } catch (NumberFormatException | FactoryException | TransformException e) {
        throw new SolrException(SolrException.ErrorCode.BAD_REQUEST, "Invalid search point", e);
      }
    }
    throw new SolrException(SolrException.ErrorCode.BAD_REQUEST, "Invalid search point");
  }

  /**
   * Clear the index for a layer.
   *
   * @param searchLayerId the layer id
   * @throws IOException if an I/O error occurs
   * @throws SolrServerException if a Solr error occurs
   */
  public void clearIndexForLayer(@NotNull Long searchLayerId) throws IOException, SolrServerException {

    QueryResponse response =
        solrClient.query(new SolrQuery("exists(query(" + SEARCH_LAYER + ":" + searchLayerId + "))"));
    if (response.getResults().getNumFound() > 0) {
      logger.info("Clearing index for searchLayer {}", searchLayerId);
      UpdateResponse updateResponse = solrClient.deleteByQuery(SEARCH_LAYER + ":" + searchLayerId);
      logger.trace("Delete response status: {}", updateResponse.getStatus());
      updateResponse = solrClient.commit();
      logger.trace("Commit response status: {}", updateResponse.getStatus());
    } else {
      logger.info("No index to clear for layer {}", searchLayerId);
    }
  }

  /**
   * Search in the index for a layer. The given query is augmented to filter on the {@code solrLayerId}.
   *
   * @param searchIndex the search index
   * @param solrQuery the query, when {@code null} or empty, the query is set to {@code *} (match all)
   * @param solrPoint the point to search around in the application CRS, in (x y) format
   * @param solrDistance the distance to search around the point in kilometers
   * @param start the start index, starting at 0
   * @param numResultsToReturn the number of results to return
   * @param applicationCrs the CRS of the search point and of the geometries in the response
   * @return the documents
   * @throws IOException if an I/O error occurs
   * @throws SolrServerException if a Solr error occurs
   */
  public SearchResponse findInIndex(
      @NotNull SearchIndex searchIndex,
      String solrQuery,
      String solrFilterQuery,
      String solrPoint,
      Double solrDistance,
      int start,
      int numResultsToReturn,
      String applicationCrs)
      throws IOException, SolrServerException, SolrException {

    if (null == solrQuery || solrQuery.isBlank()) {
      solrQuery = "*";
    }

    logger.info("Query index for '{}' in {} (id {})", solrQuery, searchIndex.getName(), searchIndex.getId());

    MathTransform toApplication = null;

    if (searchIndex.getSourceCrs() != null && applicationCrs != null) {
      try {
        toApplication = TransformationUtil.getTransformation(searchIndex.getSourceCrs(), applicationCrs);
      } catch (FactoryException e) {
        logger.error(
            "Could not create transformation between search index CRS {} and application CRS {}",
            searchIndex.getSourceCrs(),
            applicationCrs,
            e);
      }
    }

    final MathTransform resultTransform = toApplication;

    // TODO We could escape special/syntax characters, but that also prevents using
    //      keys like ~ and *
    // solrQuery = ClientUtils.escapeQueryChars(solrQuery);

    final SolrQuery query = new SolrQuery(INDEX_SEARCH_FIELD + ":" + solrQuery)
        .setShowDebugInfo(logger.isDebugEnabled())
        .setTimeAllowed(solrQueryTimeout)
        .setIncludeScore(true)
        .setFields(INDEX_FID_FIELD, INDEX_DISPLAY_FIELD, INDEX_SOURCE_GEOM_FIELD)
        .addFilterQuery(SEARCH_LAYER + ":" + searchIndex.getId())
        .setSort("score", SolrQuery.ORDER.desc)
        .addSort(SEARCH_ID_FIELD, SolrQuery.ORDER.asc)
        .setRows(numResultsToReturn)
        .setStart(start);

    if (null != solrFilterQuery && !solrFilterQuery.isBlank()) {
      query.addFilterQuery(solrFilterQuery);
    }
    if (null != solrPoint && null != solrDistance) {
      if (null == solrFilterQuery
          || !(solrFilterQuery.startsWith("{!geofilt") || solrFilterQuery.startsWith("{!bbox"))) {
        query.addFilterQuery("{!geofilt sfield=" + INDEX_GEOM_FIELD + "}");
      }

      query.add("pt", toWgs84Point(solrPoint, applicationCrs));
      query.add("d", solrDistance.toString());
    }
    query.set("q.op", "AND");
    logger.debug("Solr query: {}", query);

    final QueryResponse response = solrClient.query(query);
    logger.trace("response: {}", response);

    final SolrDocumentList solrDocumentList = response.getResults();
    logger.debug("Found {} solr documents", solrDocumentList.getNumFound());
    final SearchResponse searchResponse = new SearchResponse()
        .total(solrDocumentList.getNumFound())
        .start(response.getResults().getStart())
        .maxScore(solrDocumentList.getMaxScore());
    response.getResults().forEach(solrDocument -> {
      List<String> displayValues = solrDocument.getFieldValues(INDEX_DISPLAY_FIELD).stream()
          .map(Object::toString)
          .toList();
      Object geom = solrDocument.getFieldValue(INDEX_SOURCE_GEOM_FIELD);
      if (geom != null) {
        String geometry = geom.toString();

        if (resultTransform != null) {
          Geometry parsedGeometry = GeometryProcessor.wktToGeometry(geometry);
          if (parsedGeometry != null) {
            geometry = GeometryProcessor.geometryToWKT(
                GeometryProcessor.transformGeometry(parsedGeometry, resultTransform));
          }
        }

        searchResponse.addDocumentsItem(new SearchDocument()
            .fid(solrDocument.getFieldValue(INDEX_FID_FIELD).toString())
            .geometry(geometry)
            .displayValues(displayValues));
      }
    });

    return searchResponse;
  }

  /**
   * Close the wrapped Solr client.
   *
   * @throws IOException if an I/O error occurs
   */
  @Override
  public void close() throws IOException {
    if (null != this.solrClient) this.solrClient.close();
  }

  /**
   * A string field to return in search results. This has no docValues, because these are limited to 32766 bytes and a
   * geometry can be larger.
   */
  private static Map<String, Object> storedOnlyStringField(String name) {
    return Map.of("name", name, "type", "string", "indexed", false, "stored", true, "docValues", false);
  }

  /** Check for something in the schema, Solr responds with a 404 when it does not exist. */
  private boolean existsInSchema(SolrRequest<?> schemaRequest) throws SolrServerException, IOException {
    try {
      schemaRequest.process(solrClient);
      return true;
    } catch (RemoteSolrException e) {
      if (e.code() == SolrException.ErrorCode.NOT_FOUND.code) {
        return false;
      }
      throw e;
    }
  }

  /** Programmatically create the schema if it does not exist. */
  private void createSchemaIfNotExists() throws SolrServerException, IOException {
    synchronized (SCHEMA_LOCK) {
      if (existsInSchema(new SchemaRequest.FieldType(SOLR_OUTDATED_SPATIAL_FIELDNAME))) {
        throw new SolrServerException(
            "The Solr schema is outdated, delete the Solr data and rebuild the search indexes");
      }
      if (!existsInSchema(new SchemaRequest.FieldType(SOLR_SPATIAL_FIELDNAME))) {
        createGeometryFieldType();
      }
      for (Map<String, Object> field : SOLR_SEARCH_FIELDS) {
        final String fieldName = field.get("name").toString();
        if (!existsInSchema(new SchemaRequest.Field(fieldName))) {
          logger.info("Creating Solr field {}.", fieldName);
          new SchemaRequest.AddField(field).process(solrClient);
        }
      }
    }
  }

  private void createGeometryFieldType() throws SolrServerException, IOException {
    logger.info(
        "Creating Solr field type for {} with validation rule {}",
        SOLR_SPATIAL_FIELDNAME,
        solrGeometryValidationRule);
    final FieldTypeDefinition spatialFieldTypeDef = new FieldTypeDefinition();
    // Don't use solr.RptWithGeometrySpatialField for exact results: spatial4j 0.8 can't read polygons with the JTS
    // version in our Solr image
    spatialFieldTypeDef.setAttributes(Map.ofEntries(
        Map.entry("name", SOLR_SPATIAL_FIELDNAME),
        Map.entry("class", "solr.SpatialRecursivePrefixTreeFieldType"),
        Map.entry("spatialContextFactory", "JTS"),
        Map.entry("geo", true),
        Map.entry("distanceUnits", "kilometers"),
        Map.entry("format", "WKT"),
        Map.entry("autoIndex", true),
        Map.entry("distErrPct", "0.025"),
        Map.entry("maxDistErr", "0.001"),
        Map.entry("prefixTree", "packedQuad"),
        // see
        // https://locationtech.github.io/spatial4j/apidocs/org/locationtech/spatial4j/context/jts/ValidationRule.html
        Map.entry("validationRule", solrGeometryValidationRule)));
    new SchemaRequest.AddFieldType(spatialFieldTypeDef).process(solrClient);
  }
}
