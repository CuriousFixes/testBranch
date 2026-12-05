FROM golang:1.27.4-alpine3.24@sha256:70bd7ddea8b6cbe5d6943cde279d6b67feb10cc924fb9100d1d8757c1575b280 AS builder
WORKDIR /src
ADD https://github.com/Shopify/toxiproxy/archive/3ccd6a79cbc6c6a72b884d295ad314b75cdf3962.tar.gz /tmp/source.tar.gz
RUN echo 'ba71e21340349523ce0bae77ec4cdbde3b47ba43a927f810598a3eecb14c3dc0  /tmp/source.tar.gz' | sha256sum -c - \
    && tar -xzf /tmp/source.tar.gz --strip-components=1 -C /src \
    && GOTOOLCHAIN=local go get github.com/klauspost/compress@v1.18.7 golang.org/x/sys@v0.44.0 \
    && go mod tidy && go mod verify \
    && GOTOOLCHAIN=local go test -timeout=120s ./... \
    && CGO_ENABLED=0 GOTOOLCHAIN=local go build -buildvcs=false -trimpath -ldflags='-s -w' -o /out/toxiproxy-server ./cmd/server \
    && CGO_ENABLED=0 GOTOOLCHAIN=local go build -buildvcs=false -trimpath -ldflags='-s -w' -o /out/toxiproxy-cli ./cmd/cli
FROM scratch
COPY --from=builder /out/toxiproxy-server /toxiproxy-server
COPY --from=builder /out/toxiproxy-cli /toxiproxy-cli
COPY --from=builder /src/LICENSE /LICENSE
EXPOSE 8474 8666-8700
ENTRYPOINT ["/toxiproxy-server"]
CMD ["-host", "0.0.0.0"]
