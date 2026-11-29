package com.healbo.knowledge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.milvus.v2.client.ConnectConfig;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.ConsistencyLevel;
import io.milvus.v2.common.DataType;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.collection.request.CreateCollectionReq;
import io.milvus.v2.service.collection.request.DescribeCollectionReq;
import io.milvus.v2.service.collection.request.HasCollectionReq;
import io.milvus.v2.service.collection.response.DescribeCollectionResp;
import io.milvus.v2.service.vector.request.DeleteReq;
import io.milvus.v2.service.vector.request.SearchReq;
import io.milvus.v2.service.vector.request.UpsertReq;
import io.milvus.v2.service.vector.request.data.FloatVec;
import io.milvus.v2.service.vector.response.SearchResp;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class MilvusKnowledgeStore implements AutoCloseable {
    private static final String VECTOR_FIELD = "embedding";
    private static final String CHUNK_ID_FIELD = "chunkId";

    private final String host;
    private final int port;
    private final String collectionName;
    private final int dimension;
    private volatile MilvusClientV2 client;
    private volatile boolean closed;

    public MilvusKnowledgeStore(String host, int port, String collectionName, int dimension) {
        if (dimension <= 0) {
            throw new IllegalArgumentException("Embedding dimension must be positive");
        }
        this.host = host;
        this.port = port;
        this.collectionName = collectionName;
        this.dimension = dimension;
    }

    public void upsert(String chunkId, float[] vector, Map<String, String> metadata) {
        validateVector(vector);
        Objects.requireNonNull(chunkId, "chunkId");
        Objects.requireNonNull(metadata, "metadata");

        JsonObject row = new JsonObject();
        metadata.forEach(row::addProperty);
        row.addProperty(CHUNK_ID_FIELD, chunkId);
        JsonArray values = new JsonArray();
        for (float value : vector) {
            values.add(value);
        }
        row.add(VECTOR_FIELD, values);

        client().upsert(UpsertReq.builder()
            .collectionName(collectionName)
            .data(List.of(row))
            .build());
    }

    public List<VectorMatch> search(float[] vector, int topK, Long departmentId) {
        validateVector(vector);
        if (topK <= 0) {
            throw new IllegalArgumentException("topK must be positive");
        }

        String filter = "approvalStatus == \"APPROVED\"";
        if (departmentId != null) {
            filter += " && departmentId == \"" + departmentId + "\"";
        }
        SearchResp response = client().search(SearchReq.builder()
            .collectionName(collectionName)
            .annsField(VECTOR_FIELD)
            .metricType(IndexParam.MetricType.COSINE)
            .topK(topK)
            .filter(filter)
            .outputFields(List.of(CHUNK_ID_FIELD))
            .data(List.of(new FloatVec(vector)))
            .consistencyLevel(ConsistencyLevel.STRONG)
            .build());

        return response.getSearchResults().get(0).stream()
            .map(result -> new VectorMatch(
                String.valueOf(result.getEntity().get(CHUNK_ID_FIELD)), result.getScore()))
            .toList();
    }

    public void delete(Collection<String> chunkIds) {
        Objects.requireNonNull(chunkIds, "chunkIds");
        if (chunkIds.isEmpty()) {
            return;
        }
        client().delete(DeleteReq.builder()
            .collectionName(collectionName)
            .ids(new ArrayList<Object>(chunkIds))
            .build());
    }

    @PreDestroy
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        MilvusClientV2 clientToClose = client;
        client = null;
        if (clientToClose != null) {
            clientToClose.close();
        }
    }

    private void validateVector(float[] vector) {
        if (vector == null || vector.length != dimension) {
            throw new IllegalArgumentException(
                "Embedding dimension must be " + dimension + ", got " + (vector == null ? 0 : vector.length));
        }
    }

    private MilvusClientV2 client() {
        if (closed) {
            throw new IllegalStateException("MilvusKnowledgeStore is closed");
        }
        MilvusClientV2 clientSnapshot = client;
        if (clientSnapshot == null) {
            synchronized (this) {
                if (closed) {
                    throw new IllegalStateException("MilvusKnowledgeStore is closed");
                }
                clientSnapshot = client;
                if (clientSnapshot == null) {
                    MilvusClientV2 newClient = new MilvusClientV2(ConnectConfig.builder()
                        .uri("http://" + host + ":" + port)
                        .build());
                    try {
                        ensureCollection(newClient);
                    } catch (RuntimeException exception) {
                        newClient.close();
                        throw exception;
                    }
                    client = newClient;
                    clientSnapshot = newClient;
                }
            }
        }
        return clientSnapshot;
    }

    private void ensureCollection(MilvusClientV2 milvus) {
        if (Boolean.TRUE.equals(milvus.hasCollection(HasCollectionReq.builder()
            .collectionName(collectionName)
            .build()))) {
            validateExistingCollection(milvus);
            return;
        }
        milvus.createCollection(CreateCollectionReq.builder()
            .collectionName(collectionName)
            .dimension(dimension)
            .primaryFieldName(CHUNK_ID_FIELD)
            .idType(DataType.VarChar)
            .maxLength(256)
            .autoID(false)
            .vectorFieldName(VECTOR_FIELD)
            .metricType(IndexParam.MetricType.COSINE.name())
            .enableDynamicField(true)
            .consistencyLevel(ConsistencyLevel.STRONG)
            .build());
    }

    private void validateExistingCollection(MilvusClientV2 milvus) {
        DescribeCollectionResp description = milvus.describeCollection(DescribeCollectionReq.builder()
            .collectionName(collectionName)
            .build());
        CreateCollectionReq.CollectionSchema schema = description == null ? null : description.getCollectionSchema();
        CreateCollectionReq.FieldSchema vectorField = schema == null ? null : schema.getField(VECTOR_FIELD);
        if (vectorField == null || vectorField.getDimension() == null) {
            throw new IllegalStateException("Milvus collection '" + collectionName
                + "' is missing vector field '" + VECTOR_FIELD + "' or its dimension");
        }
        if (vectorField.getDimension() != dimension) {
            throw new IllegalStateException("Milvus collection '" + collectionName
                + "' vector field '" + VECTOR_FIELD + "' has dimension " + vectorField.getDimension()
                + ", but configured embedding dimension is " + dimension
                + ". Recreate and reindex the collection before starting the API.");
        }
    }

    public record VectorMatch(String chunkId, double score) {}
}
