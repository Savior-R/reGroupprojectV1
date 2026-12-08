# M10 search image: Elasticsearch 8.15 + IK Chinese analysis + pinyin.
# Plugin versions must match the Elasticsearch version exactly.
ARG ES_IMAGE=docker.elastic.co/elasticsearch/elasticsearch
ARG ES_VERSION=8.15.3
FROM ${ES_IMAGE}:${ES_VERSION}

USER root
ARG ES_VERSION=8.15.3
RUN bin/elasticsearch-plugin install --batch \
        "https://get.infini.cloud/elasticsearch/analysis-ik/${ES_VERSION}" \
    && bin/elasticsearch-plugin install --batch \
        "https://get.infini.cloud/elasticsearch/analysis-pinyin/${ES_VERSION}" \
    && chown -R 1000:0 /usr/share/elasticsearch/plugins

COPY config/analysis /usr/share/elasticsearch/config/analysis
RUN chown -R 1000:0 /usr/share/elasticsearch/config/analysis

USER elasticsearch
