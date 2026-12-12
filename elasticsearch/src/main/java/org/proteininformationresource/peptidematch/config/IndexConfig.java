package org.proteininformationresource.peptidematch.config;

/**
 * ElasticSearch index mapping configuration for PeptideMatch.
 *
 * Defines the index name, analyzers, and field mappings for standard UniProt FASTA headers.
 *
 * Fields are derived from the UniProt KB FASTA definition line:
 * >db|UniqueIdentifier|EntryName ProteinName OS=OrganismName OX=OrganismIdentifier GN=GeneName PE=ProteinExistence SV=SequenceVersion
 */
public class IndexConfig {

    public static final String INDEX_NAME = "peptidematch";

    /** Default number of primary shards for a new index. */
    public static final int DEFAULT_SHARDS = 16;

    /** Default number of replicas per primary shard for a new index. */
    public static final int DEFAULT_REPLICAS = 1;

    /**
     * Returns the ElasticSearch index mapping as a JSON string.
     *
     * Mapping design:
     * - originalSeq: text field with ngram analyzer for exact substring matching
     * - originalSeq.ltoi: sub-field with L→I char_filter for isobaric leucine/isoleucine matching
     * - All other fields: keyword (not analyzed) for exact match filtering
     *
     * The L→I equivalence uses a char_filter instead of a separate field,
     * saving ~50% storage by avoiding duplicate sequence data.
     */
    public static String getIndexMapping() {
        return getIndexMapping(DEFAULT_SHARDS, DEFAULT_REPLICAS);
    }

    /**
     * Returns the index mapping with the given shard and replica counts.
     * The counts only take effect when an index is created; the shard count cannot be
     * changed afterwards without splitting or re-indexing.
     *
     * @param shards   number of primary shards (at least 1)
     * @param replicas number of replicas per primary shard (0 or more)
     */
    public static String getIndexMapping(int shards, int replicas) {
        if (shards < 1) {
            throw new IllegalArgumentException("shards must be at least 1: " + shards);
        }
        if (replicas < 0) {
            throw new IllegalArgumentException("replicas must not be negative: " + replicas);
        }
        return MAPPING_TEMPLATE
                .replace("@SHARDS@", Integer.toString(shards))
                .replace("@REPLICAS@", Integer.toString(replicas));
    }

    private static final String MAPPING_TEMPLATE = """
                {
                  "settings": {
                    "number_of_shards": @SHARDS@,
                    "number_of_replicas": @REPLICAS@,
                    "analysis": {
                      "analyzer": {
                        "peptide_ngram": {
                          "tokenizer": "peptide_ngram_tokenizer",
                          "filter": ["lowercase"]
                        },
                        "peptide_ngram_ltoi": {
                          "tokenizer": "peptide_ngram_tokenizer",
                          "filter": ["lowercase"],
                          "char_filter": ["l_to_i_filter"]
                        }
                      },
                      "char_filter": {
                        "l_to_i_filter": {
                          "type": "mapping",
                          "mappings": ["L => I", "l => i"]
                        }
                      },
                      "tokenizer": {
                        "peptide_ngram_tokenizer": {
                          "type": "ngram",
                          "min_gram": 3,
                          "max_gram": 3,
                          "token_chars": ["letter"]
                        }
                      }
                    }
                  },
                  "mappings": {
                    "properties": {
                      "ac":               { "type": "keyword" },
                      "proteinID":        { "type": "keyword" },
                      "proteinName":      { "type": "keyword" },
                      "organismName":     { "type": "keyword" },
                      "organismID":       { "type": "keyword" },
                      "geneName":         { "type": "keyword" },
                      "proteinEvidence":  { "type": "keyword" },
                      "sequenceVersion":  { "type": "keyword" },
                      "sptr":             { "type": "keyword" },
                      "isoform":          { "type": "keyword" },
                      "originalSeq":      {
                        "type": "text",
                        "analyzer": "peptide_ngram",
                        "store": true,
                        "fields": {
                          "ltoi": {
                            "type": "text",
                            "analyzer": "peptide_ngram_ltoi"
                          }
                        }
                      },
                      "length":           { "type": "integer" },
                      "boost":            { "type": "float" }
                    }
                  }
                }
                """;
}
