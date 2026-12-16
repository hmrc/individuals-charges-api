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

package api.controllers

import api.config.MockAppConfig
import api.models.auth.UserDetails
import api.models.errors.*
import api.services.{EnrolmentsAuthService, MockEnrolmentsAuthService, MockMtdIdLookupService, MtdIdLookupService}
import api.utils.{IdGenerator, MockIdGenerator}
import play.api.Configuration
import play.api.libs.json.JsObject
import play.api.mvc.{Action, AnyContent, Result}
import uk.gov.hmrc.auth.core.Enrolment
import uk.gov.hmrc.auth.core.authorise.Predicate

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

class AuthorisedControllerSpec extends ControllerBaseSpec with MockAppConfig {

  private val nino  = "AA123456A"
  private val mtdId = "X123567890"

  "Calling an action" when {

    "the user is authorised" should {
      "return a 200" in new Test {
        MockedMtdIdLookupService
          .lookup(nino)
          .returns(Future.successful(Right(mtdId)))

        MockedEnrolmentsAuthService.authoriseUser()

        val result: Future[Result] = controller.action(nino)(fakeGetRequest)
        status(result) shouldBe OK
      }

      "attach a correlation ID when the action is invoked without one" in new Test {
        MockedMtdIdLookupService.lookup(nino) returns Future.successful(Right(mtdId))
        MockedEnrolmentsAuthService.authoriseUser()

        val result = controller.action(nino)(fakeGetRequest)

        status(result) shouldBe OK
      }

      "preserve an existing correlation ID in the action request" in new Test {
        MockedMtdIdLookupService.lookup(nino) returns Future.successful(Right(mtdId))
        MockedEnrolmentsAuthService.authoriseUser()

        val correlationId = "a1e8057e-fbbc-47a8-a8b4-78d9f015c253"
        val request       = fakeGetRequest.addAttr(RequestContext.CorrelationIdKey, correlationId)
        val result        = controller.action(nino, correlationId)(request)

        status(result) shouldBe OK
      }
    }

    "the Primary Agent is authorised and supporting agents aren't allowed for this endpoint" should {
      "return a 200" in new Test {
        override def endpointAllowsSupportingAgents: Boolean = false

        MockedMtdIdLookupService.lookup(nino) returns Future.successful(Right(mtdId))

        MockedEnrolmentsAuthService
          .authoriseAgent(mtdId)
          .returns(Future.successful(Right(UserDetails(mtdId, "Agent", Some("arn")))))

        val result: Future[Result] = controller.action(nino)(fakeGetRequest)
        status(result) shouldBe OK
      }
    }

    "the supporting agent is authorised" should {
      "return a 200" in new Test {
        MockedMtdIdLookupService.lookup(nino) returns Future.successful(Right(mtdId))

        MockedEnrolmentsAuthService
          .authoriseAgent(mtdId, supportingAgentAccessAllowed = true)
          .returns(Future.successful(Right(UserDetails(mtdId, "Agent", Some("arn")))))

        val result: Future[Result] = controller.action(nino)(fakeGetRequest)
        status(result) shouldBe OK
      }
    }

    "the supporting agent is not authorised" should {
      "return a 403" in new Test {
        MockedMtdIdLookupService.lookup(nino) returns Future.successful(Right(mtdId))

        MockedEnrolmentsAuthService
          .authoriseAgent(mtdId, supportingAgentAccessAllowed = true)
          .returns(Future.successful(Left(ClientOrAgentNotAuthorisedError)))

        val result: Future[Result] = controller.action(nino)(fakeGetRequest)
        status(result) shouldBe FORBIDDEN
      }
    }

    "the EnrolmentsAuthService returns an error" should {
      "return that error with its status code" in new Test {
        MockedMtdIdLookupService.lookup(nino) returns Future.successful(Right(mtdId))

        MockedEnrolmentsAuthService
          .authoriseAgent(mtdId, supportingAgentAccessAllowed = true)
          .returns(Future.successful(Left(BadRequestError)))

        val result: Future[Result] = controller.action(nino)(fakeGetRequest)
        status(result) shouldBe BadRequestError.httpStatus
        contentAsJson(result) shouldBe BadRequestError.asJson
      }
    }

    "the MtdIdLookupService returns an error" should {
      "return that error with its status code" in new Test {
        MockedMtdIdLookupService.lookup(nino) returns Future.successful(Left(BadRequestError))

        val result: Future[Result] = controller.action(nino)(fakeGetRequest)
        status(result) shouldBe BadRequestError.httpStatus
        contentAsJson(result) shouldBe BadRequestError.asJson
      }

      "return the request correlation ID and standard headers" in new Test {
        MockedMtdIdLookupService.lookup(nino) returns Future.successful(Left(NinoFormatError))

        val correlationId = "a1e8057e-fbbc-47a8-a8b4-78d9f015c253"
        val request       = fakeGetRequest.addAttr(RequestContext.CorrelationIdKey, correlationId)
        val result        = controller.action(nino)(request)

        status(result) shouldBe BAD_REQUEST
        contentAsJson(result) shouldBe NinoFormatError.asJson
        header("X-CorrelationId", result) shouldBe Some(correlationId)
        header("X-Content-Type-Options", result) shouldBe Some("nosniff")
      }
    }

    "the nino is invalid" should {
      "return a 400" in new Test {
        MockedMtdIdLookupService
          .lookup(nino)
          .returns(Future.successful(Left(NinoFormatError)))

        val result: Future[Result] = controller.action(nino)(fakeGetRequest)
        status(result) shouldBe BAD_REQUEST
      }
    }

    "the nino is valid but invalid bearer token" should {
      "return a 401" in new Test {
        MockedMtdIdLookupService
          .lookup(nino)
          .returns(Future.successful(Left(InvalidBearerTokenError)))

        val result: Future[Result] = controller.action(nino)(fakeGetRequest)
        status(result) shouldBe UNAUTHORIZED
      }
    }

  }

  "authorisation checks fail when retrieving the MTD ID" should {
    "return a 403" in new Test {
      MockedMtdIdLookupService
        .lookup(nino)
        .returns(Future.successful(Left(ClientOrAgentNotAuthorisedError)))

      val result: Future[Result] = controller.action(nino)(fakeGetRequest)
      status(result) shouldBe FORBIDDEN
    }
  }

  "an error occurs retrieving the MTD ID" should {
    "return a 500" in new Test {
      MockedMtdIdLookupService
        .lookup(nino)
        .returns(Future.successful(Left(InternalError)))

      val result: Future[Result] = controller.action(nino)(fakeGetRequest)
      status(result) shouldBe INTERNAL_SERVER_ERROR
    }
  }

  "Lookup and authorisation error responses" should {
    val requestCorrelationId = "a1e8057e-fbbc-47a8-a8b4-78d9f015c253"

    Seq[MtdError](NinoFormatError, InvalidBearerTokenError, ClientOrAgentNotAuthorisedError, InternalError).foreach { error =>
      s"return standard headers for lookup error ${error.code}" in new Test {
        MockedMtdIdLookupService.lookup(nino) returns Future.successful(Left(error))
        val request = fakeGetRequest.addAttr(RequestContext.CorrelationIdKey, requestCorrelationId)
        val result  = controller.action(nino)(request)

        status(result) shouldBe error.httpStatus
        contentAsJson(result) shouldBe error.asJson
        header("X-CorrelationId", result) shouldBe Some(requestCorrelationId)
        header("X-Content-Type-Options", result) shouldBe Some("nosniff")
      }
    }

    Seq[MtdError](ClientOrAgentNotAuthorisedError, InternalError).foreach { error =>
      s"return standard headers for authorisation error ${error.code}" in new Test {
        MockedMtdIdLookupService.lookup(nino) returns Future.successful(Right(mtdId))
        MockedEnrolmentsAuthService
          .authoriseAgent(mtdId, supportingAgentAccessAllowed = true)
          .returns(Future.successful(Left(error)))

        val request = fakeGetRequest.addAttr(RequestContext.CorrelationIdKey, requestCorrelationId)
        val result  = controller.action(nino)(request)

        status(result) shouldBe error.httpStatus
        contentAsJson(result) shouldBe error.asJson
        header("X-CorrelationId", result) shouldBe Some(requestCorrelationId)
        header("X-Content-Type-Options", result) shouldBe Some("nosniff")
      }
    }
  }

  trait Test extends MockEnrolmentsAuthService with MockMtdIdLookupService with MockIdGenerator {
    val generatedCorrelationId = "test-correlation-id"

    MockedIdGenerator.generateCorrelationId.returns(generatedCorrelationId).anyNumberOfTimes()

    class TestController extends AuthorisedController(cc) {
      val endpointName = "test-endpoint"

      override val authService: EnrolmentsAuthService = mockEnrolmentsAuthService
      override val lookupService: MtdIdLookupService  = mockMtdIdLookupService
      override val idGenerator: IdGenerator           = mockIdGenerator

      def action(nino: String, expectedCorrelationId: String = generatedCorrelationId): Action[AnyContent] =
        authorisedAction(nino).async { request =>
          request.attrs.get(RequestContext.CorrelationIdKey) shouldBe Some(expectedCorrelationId)
          Future.successful(Ok(JsObject.empty))
        }

    }

    lazy val controller = new TestController()

    protected def supportingAgentsFeatureEnabled: Boolean = true

    protected def endpointAllowsSupportingAgents: Boolean = true

    MockedAppConfig.featureSwitchConfig.anyNumberOfTimes() returns Configuration(
      "supporting-agents-access-control.enabled" -> supportingAgentsFeatureEnabled
    )

    MockedAppConfig
      .endpointAllowsSupportingAgents(controller.endpointName)
      .anyNumberOfTimes() returns endpointAllowsSupportingAgents

    protected final val primaryAgentPredicate: Predicate = Enrolment("HMRC-MTD-IT")
      .withIdentifier("MTDITID", mtdId)
      .withDelegatedAuthRule("mtd-it-auth")

    protected final val supportingAgentPredicate: Predicate = Enrolment("HMRC-MTD-IT-SUPP")
      .withIdentifier("MTDITID", mtdId)
      .withDelegatedAuthRule("mtd-it-auth-supp")

  }

}
