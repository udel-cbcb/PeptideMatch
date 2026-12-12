package org.proteininformationresource.peptidematch.opensearch;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.query_dsl.BoolQuery;
import org.opensearch.client.opensearch.core.CountRequest;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.opensearch.core.search.Hit;
import org.opensearch.client.opensearch.core.search.TotalHits;

/**
 * OpenSearch-based peptide search service.
 * Uses match_phrase queries on ngram-tokenized fields for exact substring matching.
 */
public class OSSearchService {

    public static final String DEFAULT_INDEX = "peptidematch";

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

    private final OpenSearchClient client;
    private final String indexName;

    public OSSearchService(OpenSearchClient client) {
        this(client, DEFAULT_INDEX);
    }

    public OSSearchService(OpenSearchClient client, String indexName) {
        this.client = client;
        this.indexName = indexName;
    }

    private BoolQuery buildQuery(String peptide, String taxonids, String swissprot, String isoform, String leqi) {
        boolean leqiFlag = "Y".equals(leqi);
        String queryField = leqiFlag ? "originalSeq.ltoi" : "originalSeq";
        String queryText = leqiFlag ? peptide.replaceAll("L", "I") : peptide;

        BoolQuery.Builder b = new BoolQuery.Builder();
        b.must(m -> m.matchPhrase(mp -> mp.field(queryField).query(queryText).analyzer("peptide_ngram")));

        if (taxonids != null && !taxonids.isEmpty()) {
            String[] ids = taxonids.replaceAll("\\s", "").split(",");
            if (ids.length == 1) {
                b.filter(f -> f.term(t -> t.field("organismID").value(FieldValue.of(ids[0]))));
            } else {
                List<FieldValue> values = new ArrayList<>();
                for (String id : ids) {
                    values.add(FieldValue.of(id));
                }
                b.filter(f -> f.terms(t -> t.field("organismID").terms(tv -> tv.value(values))));
            }
        }
        if ("Y".equals(swissprot)) {
            b.filter(f -> f.term(t -> t.field("sptr").value(FieldValue.of("sp"))));
        }
        if ("N".equals(isoform)) {
            b.filter(f -> f.bool(nb -> nb.mustNot(m -> m.term(t -> t.field("isoform").value(FieldValue.of("Y"))))));
        }
        return b.build();
    }

    /** First page of results. */
    public SearchResult searchByPeptide(String peptide, String taxonids, String swissprot, String isoform,
                                        String leqi, int offset, int size, String sortBy) throws IOException {
        return execute(peptide, taxonids, swissprot, isoform, leqi, offset, size, sortBy, null);
    }

    /** Subsequent pages via search_after. */
    public SearchResult searchAfter(String peptide, String taxonids, String swissprot, String isoform,
                                    String leqi, List<String> searchAfterValues, int size, String sortBy)
            throws IOException {
        return execute(peptide, taxonids, swissprot, isoform, leqi, 0, size, sortBy, searchAfterValues);
    }

    private SearchResult execute(String peptide, String taxonids, String swissprot, String isoform, String leqi,
                                 int offset, int size, String sortBy, List<String> searchAfter) throws IOException {
        BoolQuery query = buildQuery(peptide, taxonids, swissprot, isoform, leqi);
        SearchRequest.Builder sb = new SearchRequest.Builder()
                .index(indexName)
                .maxConcurrentShardRequests(MAX_CONCURRENT_SHARD_REQUESTS)
                .query(q -> q.bool(query))
                .size(size > 0 ? size : 10000)
                .trackTotalHits(t -> t.enabled(true));
        if (searchAfter != null && !searchAfter.isEmpty()) {
            sb.searchAfter(searchAfter);
        } else {
            sb.from(offset);
        }
        applySorting(sb, sortBy);

        SearchResponse<Map> response = client.search(sb.build(), Map.class);

        List<Map<String, Object>> hits = new ArrayList<>();
        List<String> lastSortValues = null;
        for (Hit<Map> hit : response.hits().hits()) {
            Map<String, Object> source = hit.source();
            if (source != null) {
                hits.add(source);
            }
            lastSortValues = hit.sort();
        }
        TotalHits total = response.hits().total();
        return new SearchResult(total != null ? total.value() : 0, response.took(), hits, lastSortValues);
    }

    /** Count total matching documents for a peptide query. */
    public long countByPeptide(String peptide, String taxonids, String swissprot, String isoform, String leqi)
            throws IOException {
        BoolQuery query = buildQuery(peptide, taxonids, swissprot, isoform, leqi);
        CountRequest request = new CountRequest.Builder().index(indexName).query(q -> q.bool(query)).build();
        return client.count(request).count();
    }

    private void applySorting(SearchRequest.Builder builder, String sortBy) {
        String field = "ac";
        SortOrder order = SortOrder.Asc;
        if (sortBy != null && sortBy.matches("(ac|proteinID|proteinName|organismName|length)_(asc|desc)")) {
            int i = sortBy.lastIndexOf('_');
            field = sortBy.substring(0, i);
            order = sortBy.endsWith("_desc") ? SortOrder.Desc : SortOrder.Asc;
        }
        final String f = field;
        final SortOrder o = order;
        builder.sort(s -> s.field(fs -> fs.field(f).order(o)));
    }

    public record SearchResult(long totalFound, long tookMs, List<Map<String, Object>> hits,
                               List<String> sortValues) {
    }
}
