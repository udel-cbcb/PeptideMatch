package org.proteininformationresource.peptidematch.search;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.aggregations.Aggregate;
import co.elastic.clients.elasticsearch._types.aggregations.StringTermsAggregate;
import co.elastic.clients.elasticsearch._types.aggregations.StringTermsBucket;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch.core.CountRequest;
import co.elastic.clients.elasticsearch.core.CountResponse;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.TotalHits;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.proteininformationresource.peptidematch.config.IndexConfig;

/**
 * ElasticSearch-based peptide search service.
 *
 * Uses match_phrase queries on ngram-tokenized fields for exact substring matching.
 */
public class ESSearchService {

    private static final Logger logger = LoggerFactory.getLogger(ESSearchService.class);

    /** Default for the max_concurrent_shard_requests search parameter. */
    public static final long DEFAULT_MAX_CONCURRENT_SHARD_REQUESTS = 8L;

    /**
     * Shard requests a single search sends in parallel per node. Override with the system property
     * {@code max.concurrent.shard.requests} (-Dmax.concurrent.shard.requests=N) or the environment
     * variable MAX_CONCURRENT_SHARD_REQUESTS. Invalid or non-positive values fall back to the default.
     */
    static final long MAX_CONCURRENT_SHARD_REQUESTS = resolveMaxConcurrentShardRequests();

    private static long resolveMaxConcurrentShardRequests() {
        String v = System.getProperty("max.concurrent.shard.requests");
        if (v == null || v.trim().isEmpty()) {
            v = System.getenv("MAX_CONCURRENT_SHARD_REQUESTS");
        }
        if (v != null && !v.trim().isEmpty()) {
            try {
                long n = Long.parseLong(v.trim());
                if (n > 0) {
                    return n;
                }
            } catch (NumberFormatException ignored) {
                // fall through to the default
            }
        }
        return DEFAULT_MAX_CONCURRENT_SHARD_REQUESTS;
    }

    private final co.elastic.clients.elasticsearch.ElasticsearchClient client;
    private final String indexName;

    public ESSearchService(co.elastic.clients.elasticsearch.ElasticsearchClient client) {
        this.client = client;
        this.indexName = IndexConfig.INDEX_NAME;
    }

    public ESSearchService(co.elastic.clients.elasticsearch.ElasticsearchClient client, String indexName) {
        this.client = client;
        this.indexName = indexName;
    }

    /**
     * Build filter clauses for search parameters.
     */
    private void addFilters(BoolQuery.Builder boolBuilder, String taxonids,
                            String swissprot, String isoform) {
        if (taxonids != null && !taxonids.isEmpty()) {
            String[] ids = taxonids.replaceAll("\\s", "").split(",");
            if (ids.length == 1) {
                boolBuilder.filter(f -> f.term(t -> t.field("organismID").value(ids[0])));
            } else {
                List<FieldValue> fieldValues = new ArrayList<>();
                for (String id : ids) {
                    fieldValues.add(FieldValue.of(id));
                }
                boolBuilder.filter(f -> f.terms(t -> t
                        .field("organismID")
                        .terms(tv -> tv.value(fieldValues))
                ));
            }
        }
        if ("Y".equals(swissprot)) {
            boolBuilder.filter(f -> f.term(t -> t.field("sptr").value("sp")));
        }
        if ("N".equals(isoform)) {
            boolBuilder.filter(f -> f.bool(b -> b.mustNot(m -> m.term(t -> t.field("isoform").value("Y")))));
        }
    }

    /**
     * Search for peptides matching a query peptide sequence.
     */
    public SearchResult searchByPeptide(String peptide, String taxonids,
                                        String swissprot, String isoform,
                                        String leqi, int offset, int size, String sortBy) throws IOException {
        boolean leqiFlag = "Y".equals(leqi);
        String queryField = leqiFlag ? "originalSeq.ltoi" : "originalSeq";
        String queryText = leqiFlag ? peptide.replaceAll("L", "I") : peptide;

        BoolQuery.Builder boolBuilder = new BoolQuery.Builder();
        boolBuilder.must(m -> m.matchPhrase(mp -> mp
                .field(queryField)
                .query(queryText)
                .analyzer("peptide_ngram")
        ));
        addFilters(boolBuilder, taxonids, swissprot, isoform);

        SearchRequest.Builder searchBuilder = new SearchRequest.Builder()
                .index(this.indexName)
                .maxConcurrentShardRequests(MAX_CONCURRENT_SHARD_REQUESTS)
                .query(q -> q.bool(boolBuilder.build()))
                .from(offset)
                .trackTotalHits(t -> t.enabled(true));

        if (size > 0) {
            searchBuilder.size(size);
        } else {
            searchBuilder.size(10000);
        }

        applySorting(searchBuilder, sortBy);

        SearchResponse<Map> response = client.search(searchBuilder.build(), Map.class);

        List<Map<String, Object>> hits = new ArrayList<>();
        List<FieldValue> lastSortValues = null;
        for (Hit<Map> hit : response.hits().hits()) {
            Map<String, Object> source = hit.source();
            if (source != null) {
                hits.add(source);
            }
            lastSortValues = hit.sort();
        }

        TotalHits total = response.hits().total();
        long totalFound = total != null ? total.value() : 0;

        return new SearchResult(totalFound, response.took(), hits, lastSortValues);
    }

    /**
     * Search for peptides using search_after for efficient deep pagination.
     */
    public SearchResult searchAfter(String peptide, String taxonids,
                                    String swissprot, String isoform,
                                    String leqi, List<FieldValue> searchAfterValues,
                                    int size, String sortBy) throws IOException {
        boolean leqiFlag = "Y".equals(leqi);
        String queryField = leqiFlag ? "originalSeq.ltoi" : "originalSeq";
        String queryText = leqiFlag ? peptide.replaceAll("L", "I") : peptide;

        BoolQuery.Builder boolBuilder = new BoolQuery.Builder();
        boolBuilder.must(m -> m.matchPhrase(mp -> mp
                .field(queryField)
                .query(queryText)
                .analyzer("peptide_ngram")
        ));
        addFilters(boolBuilder, taxonids, swissprot, isoform);

        SearchRequest.Builder searchBuilder = new SearchRequest.Builder()
                .index(this.indexName)
                .maxConcurrentShardRequests(MAX_CONCURRENT_SHARD_REQUESTS)
                .query(q -> q.bool(boolBuilder.build()))
                .size(size)
                .trackTotalHits(t -> t.enabled(true));

        if (searchAfterValues != null && !searchAfterValues.isEmpty()) {
            searchBuilder.searchAfter(searchAfterValues);
        }

        applySorting(searchBuilder, sortBy);

        SearchResponse<Map> response = client.search(searchBuilder.build(), Map.class);

        List<Map<String, Object>> hits = new ArrayList<>();
        List<FieldValue> lastSortValues = null;
        for (Hit<Map> hit : response.hits().hits()) {
            Map<String, Object> source = hit.source();
            if (source != null) {
                hits.add(source);
            }
            lastSortValues = hit.sort();
        }

        TotalHits total = response.hits().total();
        long totalFound = total != null ? total.value() : 0;

        return new SearchResult(totalFound, response.took(), hits, lastSortValues);
    }

    /**
     * Search grouped by organism, returning match counts per organism.
     */
    public Map<String, Long> searchByPeptideWithGroup(String peptide, String leqi) throws IOException {
        boolean leqiFlag = "Y".equals(leqi);
        String queryField = leqiFlag ? "originalSeq.ltoi" : "originalSeq";
        String queryText = leqiFlag ? peptide.replaceAll("L", "I") : peptide;

        BoolQuery.Builder boolBuilder = new BoolQuery.Builder();
        boolBuilder.must(m -> m.matchPhrase(mp -> mp
                .field(queryField)
                .query(queryText)
                .analyzer("peptide_ngram")
        ));

        SearchRequest.Builder searchBuilder = new SearchRequest.Builder()
                .index(this.indexName)
                .maxConcurrentShardRequests(MAX_CONCURRENT_SHARD_REQUESTS)
                .query(q -> q.bool(boolBuilder.build()))
                .size(0)
                .trackTotalHits(t -> t.enabled(true))
                .aggregations("by_organism", a -> a.terms(t -> t
                        .field("organismID")
                        .size(10000)
                ));

        SearchResponse<Map> response = client.search(searchBuilder.build(), Map.class);

        Map<String, Long> groupCounts = new LinkedHashMap<>();
        Aggregate agg = response.aggregations().get("by_organism");
        if (agg != null) {
            StringTermsAggregate termsAgg = agg.sterms();
            if (termsAgg != null) {
                for (StringTermsBucket bucket : termsAgg.buckets().array()) {
                    String orgId = bucket.key().stringValue();
                    long count = bucket.docCount();
                    groupCounts.put(orgId, count);
                }
            }
        }

        return groupCounts;
    }

    /**
     * Search by protein accession ID.
     */
    public SearchResult searchById(String ac) throws IOException {
        BoolQuery.Builder boolBuilder = new BoolQuery.Builder();
        boolBuilder.must(m -> m.term(t -> t.field("ac").value(ac)));

        SearchRequest request = new SearchRequest.Builder()
                .index(this.indexName)
                .maxConcurrentShardRequests(MAX_CONCURRENT_SHARD_REQUESTS)
                .query(q -> q.bool(boolBuilder.build()))
                .size(100)
                .trackTotalHits(t -> t.enabled(true))
                .build();

        SearchResponse<Map> response = client.search(request, Map.class);

        List<Map<String, Object>> hits = new ArrayList<>();
        for (Hit<Map> hit : response.hits().hits()) {
            Map<String, Object> source = hit.source();
            if (source != null) {
                hits.add(source);
            }
        }

        TotalHits total = response.hits().total();
        long totalFound = total != null ? total.value() : 0;
        return new SearchResult(totalFound, response.took(), hits);
    }

    /**
     * Count total matching documents for a peptide query.
     */
    public long countByPeptide(String peptide, String taxonids, String swissprot,
                                String isoform, String leqi) throws IOException {
        boolean leqiFlag = "Y".equals(leqi);
        String queryField = leqiFlag ? "originalSeq.ltoi" : "originalSeq";
        String queryText = leqiFlag ? peptide.replaceAll("L", "I") : peptide;

        BoolQuery.Builder boolBuilder = new BoolQuery.Builder();
        boolBuilder.must(m -> m.matchPhrase(mp -> mp
                .field(queryField)
                .query(queryText)
                .analyzer("peptide_ngram")
        ));
        addFilters(boolBuilder, taxonids, swissprot, isoform);

        CountRequest request = new CountRequest.Builder()
                .index(this.indexName)
                .query(q -> q.bool(boolBuilder.build()))
                .build();

        CountResponse response = client.count(request);
        return response.count();
    }

    private void applySorting(SearchRequest.Builder builder, String sortBy) {
        if (sortBy == null || sortBy.isEmpty()) {
            builder.sort(s -> s.field(f -> f.field("ac").order(SortOrder.Asc)));
            return;
        }
        switch (sortBy) {
            case "ac_asc" -> builder.sort(s -> s.field(f -> f.field("ac").order(SortOrder.Asc)));
            case "ac_desc" -> builder.sort(s -> s.field(f -> f.field("ac").order(SortOrder.Desc)));
            case "proteinID_asc" -> builder.sort(s -> s.field(f -> f.field("proteinID").order(SortOrder.Asc)));
            case "proteinID_desc" -> builder.sort(s -> s.field(f -> f.field("proteinID").order(SortOrder.Desc)));
            case "proteinName_asc" -> builder.sort(s -> s.field(f -> f.field("proteinName").order(SortOrder.Asc)));
            case "proteinName_desc" -> builder.sort(s -> s.field(f -> f.field("proteinName").order(SortOrder.Desc)));
            case "organismName_asc" -> builder.sort(s -> s.field(f -> f.field("organismName").order(SortOrder.Asc)));
            case "organismName_desc" -> builder.sort(s -> s.field(f -> f.field("organismName").order(SortOrder.Desc)));
            case "length_asc" -> builder.sort(s -> s.field(f -> f.field("length").order(SortOrder.Asc)));
            case "length_desc" -> builder.sort(s -> s.field(f -> f.field("length").order(SortOrder.Desc)));
            default -> builder.sort(s -> s.field(f -> f.field("ac").order(SortOrder.Asc)));
        }
    }

    /**
     * Search result container.
     */
    public record SearchResult(long totalFound, long tookMs, List<Map<String, Object>> hits, List<FieldValue> sortValues) {
        public SearchResult(long totalFound, long tookMs, List<Map<String, Object>> hits) {
            this(totalFound, tookMs, hits, null);
        }
    }
}
