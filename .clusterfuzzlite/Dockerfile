FROM maven:3.9.9-eclipse-temurin-17@sha256:f58d59b6273e785ac0a4477f6e9b5ba1d7731c75b906c0f7b34076f1851318cc AS maven-dist
FROM gcr.io/oss-fuzz-base/base-builder-jvm@sha256:e79e745a06cee8b555cd645b1cce3657918ee9beb29b7a7dfa08bd832923b11a

COPY --from=maven-dist /usr/share/maven /usr/share/maven
ENV MAVEN_HOME=/usr/share/maven
ENV PATH="${MAVEN_HOME}/bin:${PATH}"

COPY . $SRC/cupoftea
COPY .clusterfuzzlite/build.sh $SRC/
WORKDIR $SRC/cupoftea
