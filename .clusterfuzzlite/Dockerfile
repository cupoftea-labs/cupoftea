FROM gcr.io/oss-fuzz-base/base-builder-jvm@sha256:e79e745a06cee8b555cd645b1cce3657918ee9beb29b7a7dfa08bd832923b11a

RUN apt-get update \
    && apt-get install -y --no-install-recommends maven \
    && rm -rf /var/lib/apt/lists/*

COPY . $SRC/cupoftea
COPY .clusterfuzzlite/build.sh $SRC/
WORKDIR $SRC/cupoftea
