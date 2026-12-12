#!/bin/bash
# Re-index Swiss-Prot and TrEMBL into the default OpenSearch index.
# Override JAR, SPROT, TREMBL, VARSPLIC, LOG, SHARDS (default 8) and REPLICAS (default 1) from the environment.
JAR="${JAR:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/opensearch/target/peptidematch-opensearch-1.0.0-SNAPSHOT.jar}"
SHARD_OPTS="--shards ${SHARDS:-8} --replicas ${REPLICAS:-1}"
MAIN=org.proteininformationresource.peptidematch.cli.PeptideMatchCMD
SPROT="${SPROT:-/data/chenc/2026/PeptideMatch/data/inputs/uniprot_sprot.fasta}"
TREMBL="${TREMBL:-/data/chenc/2026/PeptideMatch/data/inputs/uniprot_trembl.fasta}"
VARSPLIC="${VARSPLIC:-/data/chenc/2026/PeptideMatch/data/inputs/uniprot_sprot_varsplic.fasta}"  # Swiss-Prot isoforms; skipped if the file is missing
LOG="${LOG:-/data/chenc/2026/PeptideMatch/data/reindex.log}"

echo "[$(date)] Indexing Swiss-Prot..." >> "$LOG"
java -cp "$JAR" "$MAIN" index -d "$SPROT" --source sp $SHARD_OPTS >> "$LOG" 2>&1
echo "[$(date)] Swiss-Prot done." >> "$LOG"

if [ -f "$VARSPLIC" ]; then
    echo "[$(date)] Indexing Swiss-Prot isoforms..." >> "$LOG"
    java -cp "$JAR" "$MAIN" index -d "$VARSPLIC" --source sp $SHARD_OPTS >> "$LOG" 2>&1
    echo "[$(date)] Isoforms done." >> "$LOG"
else
    echo "[$(date)] WARNING: $VARSPLIC not found, isoforms not indexed." >> "$LOG"
fi

echo "[$(date)] Indexing TrEMBL (batch=10000)..." >> "$LOG"
java -cp "$JAR" "$MAIN" index -d "$TREMBL" --source tr --batch-size 10000 $SHARD_OPTS >> "$LOG" 2>&1
echo "[$(date)] All done." >> "$LOG"
