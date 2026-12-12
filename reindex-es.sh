#!/bin/bash
JAR=/data/chenc/2026/PeptideMatch/elasticsearch/target/peptidematch-elasticsearch-1.0.0-SNAPSHOT.jar
SHARD_OPTS="--shards ${SHARDS:-8} --replicas ${REPLICAS:-1}"
MAIN=org.proteininformationresource.peptidematch.cli.PeptideMatchCMD
SPROT=/data/chenc/2026/PeptideMatch/data/inputs/uniprot_sprot.fasta
TREMBL=/data/chenc/2026/PeptideMatch/data/inputs/uniprot_trembl.fasta
VARSPLIC=/data/chenc/2026/PeptideMatch/data/inputs/uniprot_sprot_varsplic.fasta  # Swiss-Prot isoforms; skipped if the file is missing
LOG=/data/chenc/2026/PeptideMatch/data/reindex.log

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
