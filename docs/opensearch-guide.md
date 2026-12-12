# PeptideMatch OpenSearch Guide

PeptideMatch can run on OpenSearch as an alternative to Elasticsearch. This guide covers the OpenSearch-specific parts: running the server, building, configuring, and using the OpenSearch modules. Everything that does not depend on the search engine (data preparation, index versioning, alias swaps, the REST API and response formats) works as described in the [Elasticsearch Guide](elasticsearch-guide.md); that guide is the reference for those topics.

> **Status:** tested against OpenSearch 2.19.0 (single node, security disabled): the `opensearch` module's unit and integration tests, CLI indexing and querying (including L/I equivalence), `update-index-os.sh` and `reindex-os.sh`, the `peptidematchwsos` integration tests through an alias, and `peptidematchapi2os` searches. This was on a three-protein FASTA, not a full UniProt release, and not on a multi-node or secured cluster, so check performance and authentication settings on your own deployment.

## Modules

| Module | Artifact | Replaces |
|--------|----------|----------|
| `opensearch` | `peptidematch-opensearch` | `elasticsearch` (indexer, search service, CLI) |
| `peptidematchwsos` | `PeptideMatchWSAsync-OS` (WAR `peptidematchws.war`) | `peptidematchwses` (async REST web service) |
| `peptidematchapi2os` | `peptidematchapi2os` (WAR) | `peptidematchapi2es` (API v2) |
| `peptidematch_async_rest_client_os` | `PeptideMatchAsyncRESTClient-OS` | `peptidematch_async_rest_client_es` (identical client; it only talks to the REST service) |

All of them use the [`opensearch-java`](https://github.com/opensearch-project/opensearch-java) 2.19.0 client over Apache HttpClient 5. `peptidematchwsos` and `peptidematchapi2os` contain their own copy of the search code (`OSClientFactory`, `OSSearchService`) and do **not** depend on the `opensearch` module, so they can be built independently. The `opensearch` module keeps the same package layout as `elasticsearch`, with the classes renamed `OSClientFactory`, `OSSearchService` and `OSIndexer`.

Do not put the `elasticsearch` and `opensearch` jars on the same classpath.

## Prerequisites

- Java 17+
- Maven 3.6+
- Docker (for OpenSearch), or an existing OpenSearch 2.x cluster

## Running OpenSearch with Docker

```bash
docker run -d \
  --name peptidematch-os \
  -p 9200:9200 -p 9600:9600 \
  -e "discovery.type=single-node" \
  -e "DISABLE_SECURITY_PLUGIN=true" \
  -e "OPENSEARCH_JAVA_OPTS=-Xms16g -Xmx16g" \
  -v $(pwd)/data/os-data:/usr/share/opensearch/data \
  opensearchproject/opensearch:2.19.0
```

`DISABLE_SECURITY_PLUGIN=true` is for local development only (plain HTTP, no authentication). For a secured cluster, leave it out, set `OPENSEARCH_INITIAL_ADMIN_PASSWORD`, and configure `https` and credentials as described under Configuration.

Check that it is up:

```bash
curl localhost:9200
```

## Building

```bash
# Indexer, search service and CLI (shaded jar with main class PeptideMatchCMD)
cd opensearch && mvn clean package -DskipTests
# -> opensearch/target/peptidematch-opensearch-1.0.0-SNAPSHOT.jar

# Web service WAR
cd peptidematchwsos && mvn clean package -DskipTests
# -> peptidematchwsos/target/peptidematchws.war

# API v2 WAR
cd peptidematchapi2os && mvn clean package
```

## Configuration

Each module reads `opensearch.properties` from its classpath (`src/main/resources/opensearch.properties`). All keys are optional; without the file the client connects to `http://localhost:9200` with no authentication.

```properties
opensearch.host=localhost
opensearch.port=9200
opensearch.scheme=http
# opensearch.username=
# opensearch.password=
```

Credentials are only sent when both username and password are set. Timeouts are fixed in `OSClientFactory`: 30 s to connect, 10 min for a response (long enough for large `search_after` pages).

The web service additionally reads `config.properties` for `workdir` and `numberperpage`, and chooses its index in this order: the `-Dindex.name=...` system property, the `index` form parameter on the request, then the default alias `peptidematch_current`.

## Index Mapping

The OpenSearch index uses the **same mapping** as the Elasticsearch one, defined in `IndexConfig.getIndexMapping()`:

- `originalSeq` is a `text` field analyzed with `peptide_ngram` (3-gram tokenizer, lowercase).
- `originalSeq.ltoi` is a sub-field whose analyzer adds an `L => I` character filter, used for isobaric Leu/Ile matching.
- All other fields (`ac`, `proteinID`, `proteinName`, `organismName`, `organismID`, `geneName`, `sptr`, `isoform`, ...) are `keyword`.
- Peptides are matched with a `match_phrase` query using the `peptide_ngram` analyzer, with `term`/`terms`/`bool` filters for taxonomy, Swiss-Prot and isoform options.

The mapping JSON is parsed by `OSIndexer.buildCreateRequest(...)`, which builds the create-index request from its `settings` and `mappings` sections. An index created by the Elasticsearch indexer cannot simply be copied to OpenSearch (the on-disk formats differ); re-index from the FASTA files.

## CLI Usage

Options are the same as the Elasticsearch CLI.

```bash
JAR=opensearch/target/peptidematch-opensearch-1.0.0-SNAPSHOT.jar
MAIN=org.proteininformationresource.peptidematch.cli.PeptideMatchCMD

# Index Swiss-Prot into a versioned index
java -cp $JAR $MAIN index \
  -d data/inputs/uniprot_sprot_2026_03.fasta \
  --source sp \
  --index-name peptidematch_2026_03

# Index TrEMBL (long running)
nohup java -cp $JAR $MAIN index \
  -d data/inputs/uniprot_trembl_2026_03.fasta \
  --source tr --batch-size 10000 \
  --index-name peptidematch_2026_03 \
  > logs/trembl-2026_03.log 2>&1 &

# Query
java -cp $JAR $MAIN query -q VWLRRCT -o out.txt --index-name peptidematch_2026_03
java -cp $JAR $MAIN query -q VWLRRCT -e -o out.txt      # L/I equivalence
java -cp $JAR $MAIN query -Q peptides.fasta -o out.txt  # from a FASTA file
```

```bash
# Small test index: 3 primary shards, no replicas
java -cp $JAR $MAIN index -d data/inputs/uniprot_sprot_2026_03.fasta --source sp \
  --index-name peptidematch_test --shards 3 --replicas 0
```

`--shards` and `--replicas` apply only when the index is created. If the index already exists they are ignored, and the shard count of an existing index cannot be changed without splitting or re-indexing. The force merge after indexing merges each shard down to a single segment (`max_num_segments=1`; the setting applies per shard, not to the whole index).

`index` options: `-d/--dataFile`, `--source sp|tr`, `--index-name`, `--delete-existing`, `--batch-size N`, `--shards N` (default 8), `--replicas N` (default 1). `query` options: `-q`, `-Q`, `-o`, `-e` (L/I), `-l` (list input), `--size N`, `--index-name`.

## Versioned Indexes and Aliases

Zero-downtime updates work as for Elasticsearch: index into a new `peptidematch_YYYY_MM` index, validate it, then swap the `peptidematch_current` alias with `POST /_aliases`.

```bash
curl -X POST 'localhost:9200/_aliases' -H 'Content-Type: application/json' -d '{
  "actions": [
    { "remove": { "index": "peptidematch_2026_03", "alias": "peptidematch_current" }},
    { "add":    { "index": "peptidematch_2026_06", "alias": "peptidematch_current" }}
  ]
}'
```

The `_aliases`, `_cat`, `_forcemerge` and index-creation REST endpoints are the same in OpenSearch, so the curl commands in the Elasticsearch guide apply unchanged.

### Scripts

`update-index-os.sh` and `reindex-os.sh` are the OpenSearch versions of `update-index-es.sh` and `reindex-es.sh` (which remain for Elasticsearch).

```bash
./update-index-os.sh --version 2026_06            # download, index, merge, swap alias, prune old indexes
./update-index-os.sh --version 2026_06 --dry-run
./update-index-os.sh --version 2026_06 --skip-download
./reindex-os.sh                                   # index Swiss-Prot and TrEMBL into the default index
```

Differences from the Elasticsearch scripts:

- They use `opensearch/target/peptidematch-opensearch-1.0.0-SNAPSHOT.jar` (found relative to the script).
- Settings can be overridden from the environment: `OS_HOST` (default `localhost:9200`), `ALIAS_NAME`, `DATA_DIR`, `JAR_PATH`, `SHARDS` (default 8), `REPLICAS` (default 1) for `update-index-os.sh`; `INCLUDE_ISOFORMS` (default `true`) for `update-index-os.sh`; `JAR`, `SPROT`, `TREMBL`, `VARSPLIC`, `LOG`, `SHARDS`, `REPLICAS` for `reindex-os.sh`. For example `SHARDS=4 REPLICAS=0 ./update-index-os.sh --version 2026_06`.
- `update-index-os.sh` no longer creates the index with `curl` from a mapping file (`index-mapping.json` does not exist in the repository). The indexer creates the index from `IndexConfig.getIndexMapping()` on the first `index` run.
- Both scripts also index the Swiss-Prot isoform file `uniprot_sprot_varsplic.fasta` (step 3b), as the production service does. `update-index-os.sh` downloads it as `uniprot_sprot_varsplic_<version>.fasta`; set `INCLUDE_ISOFORMS=false` to skip it. `reindex-os.sh` indexes `$VARSPLIC` if the file exists and logs a warning if it does not.
- `update-index-os.sh` still uses `grep -oP` to auto-detect the UniProt version, which needs GNU grep; on macOS pass `--version` explicitly.

## Web Service (peptidematchwsos)

```bash
# Development (Jetty, http://localhost:9090/peptidematchws/)
cd peptidematchwsos && mvn jetty:run

# Production (Tomcat 10+; the WAR uses jakarta.servlet)
# The file name sets the context path:
cp peptidematchwsos/target/peptidematchws.war $CATALINA_HOME/webapps/                # -> /peptidematchws/asyncrest/
cp peptidematchwsos/target/peptidematchws.war $CATALINA_HOME/webapps/ROOT.war        # -> /asyncrest/ (the production path)
```

Do not deploy it as `peptidematchws.war` on a Tomcat that already runs the legacy Solr `peptidematchws` webapp: it would replace it.

The endpoints, parameters and response formats are identical to the Elasticsearch service:

```bash
curl -X POST 'localhost:9090/peptidematchws/asyncrest' \
  -d 'peps=VWLRRCT&spOnly=on&format=json'
```

## Compatibility with the production service

The web services (`peptidematchwsos`, `peptidematchwses`) follow the Peptide Search asynchronous REST API of the production service (`https://peptidesearch.uniprot.org/asyncrest/`), so that the production service can be replaced without changing clients.

| Request | Behaviour |
|---|---|
| `POST /asyncrest/` with `peps`, `taxIds`, `lEQi`, `spOnly` | `202 Accepted` and a `Location` header with the job URL. `peps` and `taxIds` are comma or newline separated; `lEQi` and `spOnly` accept `on` or `Y`. `swissprot` is accepted as an alias of `spOnly`. |
| `GET /jobs/{jobId}` | `303 See Other` with `Retry-After: 30` while running (and for an unknown job); `200` `text/plain` with comma-separated accessions when finished. |
| `GET /jobs/{jobId}/parameters` | `200` `text/plain` with exactly `QueryPetides:<peptides>`, `TaxonIds:<ids>`, `lEqi:Y\|N` and `swissProtOnly:Y\|N` on separate lines (the misspelling `QueryPetides` is the production one). Unknown job: `303` with `Retry-After: 30`. |

The services are mounted under `/asyncrest/` inside their web application. To get the production path `/asyncrest/` either deploy the WAR as the root web application (`ROOT.war`), or keep a named WAR such as `peptidematchws.war` and have the reverse proxy map `/asyncrest/` to `/peptidematchws/asyncrest/`. The `Location` header of a job is built from the request URL, so behind a proxy check that it carries the public host and path (this has not been tested).

Two requirements on the data:

- **Isoforms:** the production service returns isoform accessions (for example `P63038-2`) even for Swiss-Prot-only searches, so the index must contain `uniprot_sprot_varsplic.fasta`. `update-index-os.sh` and `reindex-os.sh` index it by default (see Scripts).
- **Same release:** compare results only against an index built from the same UniProt release as the production service.

How this was checked: the same requests were sent to `https://peptidesearchtest.uniprot.org/asyncrest/` and to a local `peptidematchwsos` and `peptidematchwses` (Swiss-Prot plus isoforms, 8 shards). The status codes, content types, `Retry-After` values, the `/parameters` text and the accession sets were identical in all cases (the doc example, two peptides, taxon filter with L/I equivalence, empty and lowercase peptides, a bad taxon id and unknown job ids). Not compared: TrEMBL results without `spOnly`, and the HTML error pages (the status codes match).

The optional `/jobs/{jobId}/json` and the `format`, `isoform` and `index` form parameters are extensions that the production service does not have.

## Production Deployment

These notes cover running `peptidematchwsos` on Tomcat against an OpenSearch cluster, and moving an existing Elasticsearch deployment over. The Tomcat steps below have not been run; the service itself was tested under Jetty (see Status).

### Tomcat

- Use **Tomcat 10.x or later**. The WAR uses `jakarta.servlet`; Tomcat 9 will not load it.
- Build with `cd peptidematchwsos && mvn clean package -DskipTests`, then copy `target/peptidematchws.war` to `$CATALINA_HOME/webapps/`. The WAR file name sets the context path: `peptidematchws.war` is served under `/peptidematchws/`, `ROOT.war` at the root, and a rename such as `peptidematch.war` gives `/peptidematch/`.
- The Tomcat user must be able to write to the work directory (`workdir` in `config.properties`, default `/tmp/peptidematch-jobs`), where each job's `log.json` and `report.txt` are written.
- **OpenSearch connection settings** come from `opensearch.properties` inside the WAR (`WEB-INF/classes/opensearch.properties`). Environment variables are not read. To change the host, port, scheme or credentials either edit the file before building, or edit it in the deployed `webapps/<name>/WEB-INF/classes/` directory and restart the web application. Redeploying the WAR overwrites such an edit.
- The `index.name` entry in `config.properties` is not used by the service. The index is chosen as described below.

### Choosing the index

In priority order:

1. The system property `-Dindex.name=...`, set for Tomcat with `CATALINA_OPTS` (for example in `$CATALINA_BASE/bin/setenv.sh`): `CATALINA_OPTS="$CATALINA_OPTS -Dindex.name=peptidematch_2026_06"`.
2. The `index` form parameter on a request.
3. The default alias `peptidematch_current`.

For normal operation leave the system property unset so the service follows the alias and index updates need no restart.

### Production and test instances

To validate a new index before switching the alias, run a second instance pinned to it, as in the Elasticsearch setup:

```bash
# Test instance: separate Tomcat (or Jetty) on another port, pinned to the new index
CATALINA_OPTS="-Dindex.name=peptidematch_2026_06" ...     # or: mvn jetty:run -Djetty.port=9091 -Dindex.name=peptidematch_2026_06

curl -X POST 'localhost:9091/peptidematchws/asyncrest' -d 'peps=VWLRRCT'
```

The `index` form parameter also lets you query a specific index on the production instance without a second server: `-d 'peps=VWLRRCT&index=peptidematch_2026_06'`.

### OpenSearch cluster

- **Security:** the Docker example in this guide disables the security plugin, which is fine for development only. On a production cluster keep security on, use `opensearch.scheme=https`, and set `opensearch.username` and `opensearch.password` in `opensearch.properties`. If the cluster uses a certificate from a private CA, import it into the JVM truststore used by Tomcat, because the client does not skip certificate verification.
- **Memory:** set the OpenSearch heap with `OPENSEARCH_JAVA_OPTS` (or `jvm.options`) to at most half of the machine's RAM, and keep the data directory on fast local disk. The full TrEMBL index is very large, so size the disk with room for two index versions during an update.
- **Shards and replicas:** the mapping in `IndexConfig` creates 8 primary shards and 1 replica. On a single node the replica can never be assigned and the index reports yellow health; this does not affect searching. Set `--shards` and `--replicas` on the `index` command (or `SHARDS` / `REPLICAS` for the scripts) to match your cluster; the defaults are 8 and 1.
- **Concurrent shard requests:** every search sends `max_concurrent_shard_requests=8` (the server default is 5). Override it with the JVM system property `-Dmax.concurrent.shard.requests=N` or the environment variable `MAX_CONCURRENT_SHARD_REQUESTS`; invalid or non-positive values fall back to 8. This applies to the OpenSearch and Elasticsearch search services alike (CLI, `peptidematchwsos`, `peptidematchwses`, `peptidematchapi2os`).
- **Timeouts:** the client waits up to 10 minutes for a response. A reverse proxy in front of OpenSearch must not cut connections sooner.

### Moving an existing Elasticsearch deployment to OpenSearch

OpenSearch cannot read Elasticsearch data directories or snapshots, so the index is rebuilt from the UniProt FASTA files. The Elasticsearch deployment can stay up throughout.

1. Start OpenSearch. If it runs on the same machine as Elasticsearch, give it another port, because both default to 9200 (`http.port` for OpenSearch, and `opensearch.port` in `opensearch.properties`).
2. Build the `opensearch` and `peptidematchwsos` modules.
3. Index with `./update-index-os.sh --version <release> --skip-download` (or `./reindex-os.sh`), setting `OS_HOST` if you are not on `localhost:9200`. TrEMBL takes many hours; run it under `nohup` or `screen`.
4. Deploy `peptidematchwsos` as a second instance on a different port and compare its results with the Elasticsearch service for a set of peptides, with and without L/I equivalence and the Swiss-Prot and isoform filters.
5. When the results agree, point the production port or reverse proxy at the OpenSearch instance, and keep Elasticsearch running for a while so you can switch back.
6. From then on update with `update-index-os.sh`. The Elasticsearch scripts (`update-index-es.sh`, `reindex-es.sh`) must no longer be run against the production alias.

Clients do not change: the REST endpoints, parameters and response formats are identical (see Compatibility with the production service).

## Programmatic Use

```java
OpenSearchClient client = OSClientFactory.createClient();          // reads opensearch.properties
OSSearchService search = new OSSearchService(client, "peptidematch_current");

OSSearchService.SearchResult r = search.searchByPeptide(
        "VWLRRCT", "9606", "Y", "N", "N", 0, 100, "ac_asc");
r.totalFound();   // total matches
r.hits();         // list of document maps
r.sortValues();   // sort values of the last hit, as strings, for searchAfter(...)
```

Differences from `ESSearchService` that matter to callers:

- `SearchResult.sortValues()` is a `List<String>` (the OpenSearch 2.x client returns sort values as strings), and `searchAfter(...)` takes that list directly. In the Elasticsearch service it is a `List<FieldValue>`.
- `sortBy` accepts `ac`, `proteinID`, `proteinName`, `organismName` or `length`, each with `_asc` or `_desc`; anything else sorts by `ac` ascending.

## Running Tests

```bash
# Unit tests (no server needed)
cd opensearch && mvn test -Dtest='OSIndexerTest,IndexConfigTest,NGramAnalyzerTest,MatchPositionFinderTest,OSClientFactoryTest'

# Integration tests (need OpenSearch on localhost:9200)
mvn test -Dtest=OSSearchIntegrationTest
mvn test -Dtest=FastaVsIndexTest -Dtest.index=peptidematch_2026_03

# Web service integration test (needs the service running)
cd peptidematchwsos && mvn test -Dtest=MatchServiceIntegrationTest -Dws.port=9090
```

A plain `mvn test` runs everything, so the integration tests fail with "Connection refused" when no server is running.

## Known Pitfall: Jackson Versions

`opensearch-java` pulls in an older `jackson-core` than the `jackson-databind` 2.18.x these modules use, and mixing them fails at runtime with `NoSuchMethodError` on `ParserMinimalBase`. Each OpenSearch module therefore pins `jackson-core` to the same version as `jackson-databind`. Keep the two in step when upgrading.
