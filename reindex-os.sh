#!/bin/bash
# Re-index Swiss-Prot and TrEMBL into the default OpenSearch index.
# Override JAR, SPROT, TREMBL and LOG from the environment.
JAR="${JAR:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/opensearch/target/peptidematch-opensearch-1.0.0-SNAPSHOT.jar}"
MAIN=org.proteininformationresource.peptidematch.cli.PeptideMatchCMD
SPROT="${SPROT:-/data/chenc/2026/PeptideMatch/data/inputs/uniprot_sprot.fasta}"
TREMBL="${TREMBL:-/data/chenc/2026/PeptideMatch/data/inputs/uniprot_trembl.fasta}"
LOG="${LOG:-/data/chenc/2026/PeptideMatch/data/reindex.log}"

echo "[$(date)] Indexing Swiss-Prot..." >> "$LOG"
java -cp "$JAR" "$MAIN" index -d "$SPROT" --source sp >> "$LOG" 2>&1
echo "[$(date)] Swiss-Prot done." >> "$LOG"

echo "[$(date)] Indexing TrEMBL (batch=10000)..." >> "$LOG"
java -cp "$JAR" "$MAIN" index -d "$TREMBL" --source tr --batch-size 10000 >> "$LOG" 2>&1
echo "[$(date)] All done." >> "$LOG"
