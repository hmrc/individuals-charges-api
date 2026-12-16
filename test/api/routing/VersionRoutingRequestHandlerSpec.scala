/*
 * Copyright 2023 HM Revenue & Customs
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

import api.config.MockAppConfig
import api.controllers.RequestContext.CorrelationIdKey
import api.models.errors.{InvalidAcceptHeaderError, UnsupportedVersionError}
import api.utils.{MockIdGenerator, UnitSpec}
import org.apache.pekko.actor.ActorSystem
import org.scalatest.Inside
import org.scalatestplus.play.guice.GuiceOneAppPerSuite
import play.api.http.{HttpConfiguration, HttpErrorHandler, HttpFilters}
import play.api.mvc.*
import play.api.routing.Router
import play.api.test.FakeRequest
import play.api.test.Helpers.*

import scala.concurrent.Future

class VersionRoutingRequestHandlerSpec extends UnitSpec with Inside with MockAppConfig with GuiceOneAppPerSuite {
  test =>

  implicit private val actorSystem: ActorSystem = ActorSystem("test")

  val action: DefaultActionBuilder = app.injector.instanceOf[DefaultActionBuilder]

  import play.api.mvc.Handler
  import play.api.routing.sird.*

  object DefaultHandler extends Handler
  object V3Handler      extends Handler
  object V4Handler      extends Handler

  private val defaultRouter = Router.from { case GET(p"") =>
    DefaultHandler
  }

  private val v3Router = Router.from { case GET(p"/v3") =>
    V3Handler
  }

  private val v4Router = Router.from { case GET(p"/v4") =>
    V4Handler
  }

  private val routingMap = new VersionRoutingMap {
    override val defaultRouter: Router     = test.defaultRouter
    override val map: Map[Version, Router] = Map(Version3 -> v3Router, Version4 -> v4Router)
  }

  "Given a request that end with a trailing slash, and no version header" when {

    "the handler is found" should {
      "use it" in new Test {
        val maybeAcceptHeader: Option[String] = None

        MockedAppConfig
          .endpointsEnabled(Version3)
          .returns(true)
          .anyNumberOfTimes()

        val result: Option[Handler] = requestHandler.routeRequest(buildRequest("/"))
        result shouldBe Some(DefaultHandler)
      }
    }

    "the handler isn't found" should {
      "try without the trailing slash" in new Test {
        val maybeAcceptHeader: Option[String] = None
        MockedAppConfig.endpointsEnabled(Version3).returns(true).anyNumberOfTimes()

        val result: Option[Handler] = requestHandler.routeRequest(buildRequest(""))
        result shouldBe Some(DefaultHandler)
      }
    }
  }

  "Attaching a correlation ID to the request" should {
    "pass the correlated request to the selected router" in new Test {
      val maybeAcceptHeader: Option[String]           = Some("application/vnd.hmrc.3.0+json")
      private var routedCorrelationId: Option[String] = None

      private val capturingRouter = Router.from { case req @ GET(p"/v3") =>
        routedCorrelationId = req.attrs.get(CorrelationIdKey)
        V3Handler
      }

      override protected val routingMap: VersionRoutingMap = new VersionRoutingMap {
        override val defaultRouter: Router     = test.defaultRouter
        override val map: Map[Version, Router] = Map(Version3 -> capturingRouter, Version4 -> v4Router)
      }

      MockedAppConfig.endpointsEnabled(Version3).returns(true).anyNumberOfTimes()

      val (routedRequest, handler) = requestHandler.handlerForRequest(buildRequest("/v3"))
      val correlationId            = routedCorrelationId.getOrElse(fail("The router did not receive a correlation ID"))

      handler shouldBe V3Handler
      correlationId shouldBe "test-correlation-id"
      routedRequest.attrs.get(CorrelationIdKey) shouldBe Some(correlationId)
    }

    "pass the correlated request to the error handler when no route matches" in new Test {
      val maybeAcceptHeader: Option[String] = Some("application/vnd.hmrc.3.0+json")
      MockedAppConfig.endpointsEnabled(Version3).returns(true).anyNumberOfTimes()

      val (routedRequest, handler) = requestHandler.handlerForRequest(buildRequest("/v3/unknown"))
      val correlationId            = routedRequest.attrs.get(CorrelationIdKey).getOrElse(fail("The routed request is missing a correlation ID"))

      (errorHandler.onClientError: (RequestHeader, Int, String) => Future[Result])
        .expects(*, *, *)
        .onCall { (request: RequestHeader, statusCode: Int, _: String) =>
          statusCode shouldBe NOT_FOUND
          request.attrs.get(CorrelationIdKey) shouldBe Some(correlationId)
          Future.successful(Results.NotFound)
        }

      inside(handler) { case essentialAction: EssentialAction =>
        val result = essentialAction.apply(routedRequest)
        status(result) shouldBe NOT_FOUND
      }
    }
  }

  "Routing request with a valid version header" should {
    handleWithVersionRoutes("/v3", V3Handler, Version3)
  }

  "Routing request with another valid version header" should {
    handleWithVersionRoutes("/v4", V4Handler, Version4)
  }

  private def handleWithVersionRoutes(path: String, handler: Handler, version: Version): Unit = {

    withClue("request ends with a trailing slash...") {
      new Test {
        val maybeAcceptHeader: Option[String] = Some(s"application/vnd.hmrc.$version+json")
        MockedAppConfig.endpointsEnabled(version).returns(true).anyNumberOfTimes()

        val result: Option[Handler] = requestHandler.routeRequest(buildRequest(s"$path/"))
        result shouldBe Some(handler)
      }
    }
    withClue("request doesn't end with a trailing slash...") {
      new Test {
        val maybeAcceptHeader: Option[String] = Some(s"application/vnd.hmrc.$version+json")
        MockedAppConfig.endpointsEnabled(version).returns(true).anyNumberOfTimes()

        val result: Option[Handler] = requestHandler.routeRequest(buildRequest(s"$path"))
        result shouldBe Some(handler)
      }
    }
  }

  "Routing requests to non-default router with no version" should {

    "return 406 with standard API headers when the Accept header is missing" in new Test {
      val maybeAcceptHeader: Option[String] = None

      private val request                  = buildRequest("/v1")
      private val (routedRequest, handler) = requestHandler.handlerForRequest(request)

      inside(handler) { case ea: EssentialAction =>
        val result = ea.apply(routedRequest)

        status(result) shouldBe NOT_ACCEPTABLE
        contentAsJson(result) shouldBe InvalidAcceptHeaderError.asJson
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        header("X-Content-Type-Options", result) shouldBe Some("nosniff")
      }
    }
  }

  "Routing requests with an invalid Accept header" should {
    "return the routed request's correlation ID and standard headers" in new Test {
      val maybeAcceptHeader: Option[String] = Some("application/json")

      private val request                  = buildRequest("/v3")
      private val (routedRequest, handler) = requestHandler.handlerForRequest(request)

      inside(routedRequest.attrs.get(CorrelationIdKey)) { case Some(correlationId) =>
        inside(handler) { case ea: EssentialAction =>
          val result = ea.apply(routedRequest)

          status(result) shouldBe NOT_ACCEPTABLE
          contentAsJson(result) shouldBe InvalidAcceptHeaderError.asJson
          header("X-CorrelationId", result) shouldBe Some(correlationId)
          header("X-Content-Type-Options", result) shouldBe Some("nosniff")
        }
      }
    }
  }

  "Routing requests with unsupported version" should {

    "return 404 with the correlation ID and standard headers" in new Test {
      val maybeAcceptHeader: Option[String] = Some("application/vnd.hmrc.5.0+json")

      private val request                  = buildRequest("/v1")
      private val (routedRequest, handler) = requestHandler.handlerForRequest(request)

      inside(routedRequest.attrs.get(CorrelationIdKey)) { case Some(correlationId) =>
        inside(handler) { case ea: EssentialAction =>
          val result = ea.apply(routedRequest)

          status(result) shouldBe NOT_FOUND
          header("X-CorrelationId", result) shouldBe Some(correlationId)
          header("X-Content-Type-Options", result) shouldBe Some("nosniff")
          contentAsJson(result) shouldBe UnsupportedVersionError.asJson
        }
      }
    }
  }

  "Routing requests with retired v2 version" when {

    "return 404 Not Found" in new Test {
      val maybeAcceptHeader: Option[String] = Some("application/vnd.hmrc.5.0+json")

      private val request = buildRequest("/v2")
      inside(requestHandler.routeRequest(request)) { case Some(ea: EssentialAction) =>
        val result = ea.apply(request)
        status(result) shouldBe NOT_FOUND
        contentAsJson(result) shouldBe UnsupportedVersionError.asJson
      }
    }
  }

  "Routing requests with a disabled version" should {

    "return the routed request's correlation ID and standard headers" in new Test {
      val maybeAcceptHeader: Option[String] = Some("application/vnd.hmrc.3.0+json")
      MockedAppConfig.endpointsEnabled(Version3).returns(false)

      private val request                  = buildRequest("/v3")
      private val (routedRequest, handler) = requestHandler.handlerForRequest(request)

      inside(routedRequest.attrs.get(CorrelationIdKey)) { case Some(correlationId) =>
        inside(handler) { case ea: EssentialAction =>
          val result = ea.apply(routedRequest)

          status(result) shouldBe NOT_FOUND
          contentAsJson(result) shouldBe UnsupportedVersionError.asJson
          header("X-CorrelationId", result) shouldBe Some(correlationId)
          header("X-Content-Type-Options", result) shouldBe Some("nosniff")
        }
      }
    }
  }

  private abstract class Test extends MockIdGenerator {

    protected def maybeAcceptHeader: Option[String]
    protected val generatedCorrelationId: String = "test-correlation-id"
    private val httpConfiguration                = HttpConfiguration("context")
    private val filters                          = mock[HttpFilters]
    protected val errorHandler: HttpErrorHandler = mock[HttpErrorHandler]
    protected val routingMap: VersionRoutingMap  = test.routingMap

    protected lazy val requestHandler: VersionRoutingRequestHandler = new VersionRoutingRequestHandler(
      routingMap,
      errorHandler,
      httpConfiguration,
      mockAppConfig,
      filters,
      action,
      mockIdGenerator
    )

    protected def buildRequest(path: String): RequestHeader = maybeAcceptHeader
      .foldLeft(FakeRequest("GET", path))((req, accept) => req.withHeaders((ACCEPT, accept)))

    MockedIdGenerator.generateCorrelationId.returns(generatedCorrelationId).anyNumberOfTimes()

    (() => filters.filters).stubs().returns(Nil)
  }

}
