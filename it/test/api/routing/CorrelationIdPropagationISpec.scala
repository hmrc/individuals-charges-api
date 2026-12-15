/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package api.routing

import api.config.AppConfig
import api.connectors.DownstreamOutcome
import api.models.errors.{ClientOrAgentNotAuthorisedError, GatewayTimeoutError, InternalError, InvalidBearerTokenError, NotFoundError}
import api.services.{AuditStub, AuthStub, MtdIdLookupStub}
import api.support.IntegrationBaseSpec
import api.utils.IdGenerator
import play.api.inject.bind
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.libs.ws.writeableOf_String
import play.api.test.Helpers.*
import play.api.{Application, Environment, Mode}
import uk.gov.hmrc.http.{GatewayTimeoutException, HeaderCarrier}
import uk.gov.hmrc.http.client.HttpClientV2
import v3.pensionCharges.retrieve.RetrievePensionChargesConnector
import v3.pensionCharges.retrieve.model.request.RetrievePensionChargesRequestData
import v3.pensionCharges.retrieve.model.response.RetrievePensionChargesResponse

import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import scala.concurrent.{ExecutionContext, Future}

object CorrelationIdPropagationISpec {
  val connectorCorrelationId = new AtomicReference[Option[String]](None)
  val connectorFailure       = new AtomicReference[Throwable](new RuntimeException("Simulated unhandled downstream failure"))
}

class FailingPensionChargesConnector @Inject() (http: HttpClientV2, appConfig: AppConfig) extends RetrievePensionChargesConnector(http, appConfig) {

  override def retrievePensionCharges(request: RetrievePensionChargesRequestData)(implicit
      hc: HeaderCarrier,
      ec: ExecutionContext,
      correlationId: String): Future[DownstreamOutcome[RetrievePensionChargesResponse]] = {
    CorrelationIdPropagationISpec.connectorCorrelationId.set(Some(correlationId))
    Future.failed(CorrelationIdPropagationISpec.connectorFailure.get())
  }

}

class CorrelationIdPropagationISpec extends IntegrationBaseSpec {

  private val firstGeneratedId = new AtomicReference[Option[String]](None)

  private val recordingIdGenerator = new IdGenerator {

    override def generateCorrelationId: String = {
      val id = super.generateCorrelationId
      firstGeneratedId.compareAndSet(None, Some(id))
      id
    }

  }

  override implicit lazy val app: Application = new GuiceApplicationBuilder()
    .in(Environment.simple(mode = Mode.Dev))
    .configure(servicesConfig)
    .overrides(
      bind[IdGenerator].toInstance(recordingIdGenerator),
      bind[RetrievePensionChargesConnector].to[FailingPensionChargesConnector]
    )
    .build()

  override def beforeEach(): Unit = {
    super.beforeEach()
    firstGeneratedId.set(None)
    CorrelationIdPropagationISpec.connectorCorrelationId.set(None)
    CorrelationIdPropagationISpec.connectorFailure.set(new RuntimeException("Simulated unhandled downstream failure"))
  }

  "A malformed JSON request" should {
    "return the original correlation ID in the client error response" in {
      AuditStub.audit()

      val response = await(
        buildRequest("/pensions/AA123456A/2023-24")
          .withHttpHeaders(
            ACCEPT       -> "application/vnd.hmrc.3.0+json",
            CONTENT_TYPE -> "application/json"
          )
          .put("{")
      )

      firstGeneratedId.get() should not be None
      response.status shouldBe BAD_REQUEST
      response.header("X-CorrelationId") shouldBe firstGeneratedId.get()
      response.header("X-Content-Type-Options") shouldBe Some("nosniff")
    }
  }

  "An unknown route" should {
    "return the original correlation ID in the not-found response" in {
      AuditStub.audit()

      val response = await(
        buildRequest("/unknown-route")
          .withHttpHeaders(ACCEPT -> "application/vnd.hmrc.3.0+json")
          .get()
      )

      firstGeneratedId.get() should not be None
      response.status shouldBe NOT_FOUND
      response.json shouldBe NotFoundError.asJson
      response.header("X-CorrelationId") shouldBe firstGeneratedId.get()
      response.header("X-Content-Type-Options") shouldBe Some("nosniff")
    }
  }

  "An MTD ID lookup failure" should {
    "return the original correlation ID for an invalid bearer token" in {
      val nino = "AA123456A"
      MtdIdLookupStub.error(nino, UNAUTHORIZED)

      val response = await(
        buildRequest(s"/pensions/$nino/2023-24")
          .withHttpHeaders(ACCEPT -> "application/vnd.hmrc.3.0+json")
          .get()
      )

      firstGeneratedId.get() should not be None
      response.status shouldBe UNAUTHORIZED
      response.json shouldBe InvalidBearerTokenError.asJson
      response.header("X-CorrelationId") shouldBe firstGeneratedId.get()
      response.header("X-Content-Type-Options") shouldBe Some("nosniff")
    }
  }

  "An authorisation failure" should {
    "return the original correlation ID" in {
      val nino = "AA123456A"
      MtdIdLookupStub.ninoFound(nino)
      AuthStub.unauthorisedOther()

      val response = await(
        buildRequest(s"/pensions/$nino/2023-24")
          .withHttpHeaders(
            ACCEPT        -> "application/vnd.hmrc.3.0+json",
            AUTHORIZATION -> "Bearer test-token"
          )
          .get()
      )

      firstGeneratedId.get() should not be None
      response.status shouldBe FORBIDDEN
      response.json shouldBe ClientOrAgentNotAuthorisedError.asJson
      response.header("X-CorrelationId") shouldBe firstGeneratedId.get()
      response.header("X-Content-Type-Options") shouldBe Some("nosniff")
    }
  }

  "An unhandled exception after endpoint processing begins" should {
    "return the original correlation ID used by the connector" in {
      val nino = "AA123456A"
      AuditStub.audit()
      MtdIdLookupStub.ninoFound(nino)
      AuthStub.authorised()

      val response = await(
        buildRequest(s"/pensions/$nino/2023-24")
          .withHttpHeaders(
            ACCEPT        -> "application/vnd.hmrc.3.0+json",
            AUTHORIZATION -> "Bearer test-token"
          )
          .get()
      )

      firstGeneratedId.get() should not be None
      CorrelationIdPropagationISpec.connectorCorrelationId.get() shouldBe firstGeneratedId.get()
      response.status shouldBe INTERNAL_SERVER_ERROR
      response.json shouldBe InternalError.asJson
      response.header("X-CorrelationId") shouldBe firstGeneratedId.get()
      response.header("X-Content-Type-Options") shouldBe Some("nosniff")
    }
  }

  "A downstream gateway timeout" should {
    "return the original correlation ID" in {
      val nino = "AA123456A"
      AuditStub.audit()
      MtdIdLookupStub.ninoFound(nino)
      AuthStub.authorised()
      CorrelationIdPropagationISpec.connectorFailure.set(new GatewayTimeoutException("Simulated downstream timeout"))

      val response = await(
        buildRequest(s"/pensions/$nino/2023-24")
          .withHttpHeaders(
            ACCEPT        -> "application/vnd.hmrc.3.0+json",
            AUTHORIZATION -> "Bearer test-token"
          )
          .get()
      )

      firstGeneratedId.get() should not be None
      CorrelationIdPropagationISpec.connectorCorrelationId.get() shouldBe firstGeneratedId.get()
      response.status shouldBe GATEWAY_TIMEOUT
      response.json shouldBe GatewayTimeoutError.asJson
      response.header("X-CorrelationId") shouldBe firstGeneratedId.get()
      response.header("X-Content-Type-Options") shouldBe Some("nosniff")
    }
  }

}
