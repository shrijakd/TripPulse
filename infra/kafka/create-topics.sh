#!/bin/sh
# Creates every topic listed in topics.conf. Safe to run any number of times (--if-not-exists).
set -eu

BOOTSTRAP="${BOOTSTRAP_SERVERS:-kafka:9092}"
RF="${REPLICATION_FACTOR:-1}"
CONF="${TOPICS_CONF:-/opt/trippulse/topics.conf}"
KAFKA_TOPICS=/opt/kafka/bin/kafka-topics.sh

echo "Creating TripPulse topics on ${BOOTSTRAP} (replication factor ${RF})"

grep -vE '^[[:space:]]*(#|$)' "$CONF" | while read -r name partitions policy retention; do
  "$KAFKA_TOPICS" --bootstrap-server "$BOOTSTRAP" --create --if-not-exists \
    --topic "$name" \
    --partitions "$partitions" \
    --replication-factor "$RF" \
    --config cleanup.policy="$policy" \
    --config retention.ms="$retention"
  echo "  ok  $name  partitions=$partitions cleanup=$policy retention.ms=$retention"
done

echo "Topics now present:"
"$KAFKA_TOPICS" --bootstrap-server "$BOOTSTRAP" --list
