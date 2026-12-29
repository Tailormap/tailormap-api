/*
 * Copyright (C) 2025 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.solr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.util.List;
import org.apache.solr.client.solrj.SolrServerException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junitpioneer.jupiter.Issue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.geotools.featuresources.FeatureSourceFactoryHelper;
import org.tailormap.api.persistence.SearchIndex;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.repository.FeatureTypeRepository;
import org.tailormap.api.repository.SearchIndexRepository;
import org.tailormap.api.repository.events.SearchIndexEventHandler;

@PostgresIntegrationTest
@Execution(ExecutionMode.CONCURRENT)
class SolrHelperIntegrationTest {
  @Autowired
  private SearchIndexRepository searchIndexRepository;

  @Autowired
  private FeatureSourceFactoryHelper featureSourceFactoryHelper;

  @Autowired
  private FeatureTypeRepository featureTypeRepository;

  @Autowired
  private SolrService solrService;

  @Autowired
  private SearchIndexEventHandler searchIndexEventHandler;

  @Test
  @Issue("https://b3partners.atlassian.net/browse/HTM-1428")
  @Transactional
  void index_without_primary_key() throws Exception {
    searchIndexRepository
        .findByName("osm_no_pk")
        .ifPresentOrElse(
            searchIndex -> {
              TMFeatureType featureType =
                  featureTypeRepository.getReferenceById(searchIndex.getFeatureTypeId());
              try (SolrHelper solrHelper = new SolrHelper(this.solrService.getSolrClientForIndexing())) {
                searchIndex = solrHelper.addFeatureTypeIndex(
                    searchIndex, featureType, featureSourceFactoryHelper, searchIndexRepository);
                searchIndex = searchIndexRepository.save(searchIndex);
              } catch (IOException | SolrServerException e) {
                fail("Failed to add index", e);
              }
              assertEquals(
                  SearchIndex.Status.ERROR,
                  searchIndex.getStatus(),
                  "Expected index status to be ERROR");
              assertTrue(
                  searchIndex.getSummary().getErrorMessage().contains("primary key"),
                  "Expected error message to contain 'primary key'");
            },
            () -> fail("Index was not found"));
  }

  @Test
  @Transactional
  void should_keep_documents_of_other_index_for_same_feature_type() throws Exception {
    final TMFeatureType featureType = featureTypeRepository.getReferenceById(
        searchIndexRepository.findByName("bak").orElseThrow().getFeatureTypeId());

    try (SolrHelper solrHelper = new SolrHelper(this.solrService.getSolrClientForIndexing())) {
      final SearchIndex index1 = createIndex(solrHelper, featureType, "test-1");
      final long total = countDocuments(solrHelper, index1);
      assertTrue(total > 0);

      final SearchIndex index2 = createIndex(solrHelper, featureType, "test-2");
      assertEquals(total, countDocuments(solrHelper, index1));
      assertEquals(total, countDocuments(solrHelper, index2));

      searchIndexEventHandler.afterDeleteSearchIndexEventHandler(index1);
      assertEquals(0, countDocuments(solrHelper, index1));
      assertEquals(total, countDocuments(solrHelper, index2));

      searchIndexEventHandler.afterDeleteSearchIndexEventHandler(index2);
      assertEquals(0, countDocuments(solrHelper, index2));
    }
  }

  private SearchIndex createIndex(SolrHelper solrHelper, TMFeatureType featureType, String name) throws Exception {
    return solrHelper.addFeatureTypeIndex(
        searchIndexRepository.save(new SearchIndex()
            .setName(name)
            .setFeatureTypeId(featureType.getId())
            .setSearchFieldsUsed(List.of("identificatie"))
            .setSearchDisplayFieldsUsed(List.of("identificatie"))),
        featureType,
        featureSourceFactoryHelper,
        searchIndexRepository);
  }

  private static long countDocuments(SolrHelper solrHelper, SearchIndex searchIndex) throws Exception {
    return solrHelper
        .findInIndex(searchIndex, "*", null, null, null, 0, 1, "EPSG:28992")
        .getTotal();
  }
}
