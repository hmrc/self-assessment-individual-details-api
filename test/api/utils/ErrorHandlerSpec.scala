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

package api.utils

import api.controllers.RequestContext.CorrelationIdKey
import api.models.errors.*
import org.scalatestplus.play.guice.GuiceOneAppPerSuite
import play.api.Configuration
import play.api.libs.json.Json
import play.api.mvc.{AnyContent, RequestHeader, Result}
import play.api.test.FakeRequest
import play.api.test.Helpers.*
import uk.gov.hmrc.auth.core.InsufficientEnrolments
import uk.gov.hmrc.http.*
import uk.gov.hmrc.play.audit.http.connector.AuditConnector
import uk.gov.hmrc.play.audit.http.connector.AuditResult.Success
import uk.gov.hmrc.play.audit.model.{DataEvent, TruncationLog}
import uk.gov.hmrc.play.bootstrap.config.HttpAuditEvent

import java.time.Instant
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NoStackTrace

class ErrorHandlerSpec extends UnitSpec with GuiceOneAppPerSuite {

  "onClientError" should {
    Seq(BAD_REQUEST, UNAUTHORIZED, NOT_FOUND, METHOD_NOT_ALLOWED, UNSUPPORTED_MEDIA_TYPE, 499).foreach { statusCode =>
      s"return the request correlation ID and standard headers for client error status $statusCode" in new Test {
        val result = handler.onClientError(requestHeader.addAttr(CorrelationIdKey, correlationId), statusCode, "test")
        header("X-CorrelationId", result) shouldBe Some(correlationId)
        header("X-Content-Type-Options", result) shouldBe Some("nosniff")
      }
    }

    "generate a correlation ID when the client error request has none" in new Test {
      val result = handler.onClientError(requestHeader, BAD_REQUEST, "test")
      header("X-CorrelationId", result).getOrElse(fail("Missing X-CorrelationId")) shouldBe generatedCorrelationId
      header("X-Content-Type-Options", result) shouldBe Some("nosniff")
    }

    "return 400 with error body" when {
      "JsValidationException thrown and header is supplied" in new Test {
        val result: Future[Result] = handler.onClientError(requestHeader, BAD_REQUEST, "test")
        status(result) shouldBe BAD_REQUEST
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result) shouldBe BadRequestError.asJson
      }
    }

    "default to an INVALID_REQUEST (status code 400)" when {
      "no matching error was found" in new Test {
        val result: Future[Result] = handler.onClientError(requestHeader, statusCode = 499, "unmatched error")
        status(result) shouldBe BAD_REQUEST
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result) shouldBe Json.parse(
          """
            |{
            |  "code": "INVALID_REQUEST",
            |  "message": "unmatched error"
            |}
            |""".stripMargin
        )
      }
    }

    "return 401 with error body" when {
      "unauthorised and header is supplied" in new Test {
        val result: Future[Result] = handler.onClientError(requestHeader, UNAUTHORIZED, "test")
        status(result) shouldBe UNAUTHORIZED
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result) shouldBe ClientOrAgentNotAuthorisedError.asJson
      }
    }

    "return 404 with error body" when {
      s"URI not found" in new Test {
        val result: Future[Result] = handler.onClientError(requestHeader, NOT_FOUND, "test")
        status(result) shouldBe NOT_FOUND
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result) shouldBe NotFoundError.asJson
      }
    }

    "return 405 with error body" when {
      "invalid method type" in new Test {
        val result: Future[Result] = handler.onClientError(requestHeader, METHOD_NOT_ALLOWED, "test")
        status(result) shouldBe METHOD_NOT_ALLOWED
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result) shouldBe InvalidHttpMethodError.asJson
      }
    }

    "return 415 with error body" when {
      "unsupported body and header is supplied" in new Test {
        val result: Future[Result] = handler.onClientError(requestHeader, UNSUPPORTED_MEDIA_TYPE, "test")
        status(result) shouldBe UNSUPPORTED_MEDIA_TYPE
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result) shouldBe InvalidBodyTypeError.asJson
      }
    }
  }

  "onServerError" should {
    "return 400 with error body" when {
      "JsValidationException thrown" in new Test {
        val result: Future[Result] =
          handler.onServerError(requestHeader, new JsValidationException("test", "test", classOf[String], "errs") with NoStackTrace)
        status(result).shouldBe(BAD_REQUEST)
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result).shouldBe(BadRequestError.asJson)
      }

      "HttpException thrown" in new Test {
        val result: Future[Result] = handler.onServerError(requestHeader, new HttpException("test", 500))
        status(result).shouldBe(BAD_REQUEST)
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result).shouldBe(BadRequestError.asJson)
      }

      "UpstreamErrorResponse 400 thrown" in new Test {
        val result: Future[Result] =
          handler.onServerError(requestHeader, UpstreamErrorResponse("test", 400, 400, Map("ACCEPT" -> List("application/vnd.hmrc.1.0+json"))))
        status(result).shouldBe(BAD_REQUEST)
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result).shouldBe(BadRequestError.asJson)
      }

      "UpstreamErrorResponse 4** thrown" in new Test {
        val ex: UpstreamErrorResponse = UpstreamErrorResponse("client error", TOO_MANY_REQUESTS, TOO_MANY_REQUESTS, None.orNull)
        val result: Future[Result]    = handler.onServerError(requestHeader, ex)
        status(result) shouldBe BAD_REQUEST
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result) shouldBe BadRequestError.asJson
      }
    }

    "return 401 with error body" when {
      "AuthorisationException thrown" in new Test {
        val result: Future[Result] = handler.onServerError(requestHeader, new InsufficientEnrolments("test") with NoStackTrace)
        // TODO This really should be FORBIDDEN (403), but would need to be changed across all the APIs at once (if at all).
        status(result).shouldBe(UNAUTHORIZED)
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result).shouldBe(ClientOrAgentNotAuthorisedError.asJson)
      }
    }

    "return 404 with error body" when {
      "NotFoundException thrown" in new Test {
        val result: Future[Result] = handler.onServerError(requestHeader, new NotFoundException("test") with NoStackTrace)
        status(result).shouldBe(NOT_FOUND)
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result).shouldBe(NotFoundError.asJson)
      }
    }

    "return 500 with error body" when {
      "other exception thrown" in new Test {
        val result: Future[Result] = handler.onServerError(requestHeader, new Exception with NoStackTrace)
        status(result) shouldBe INTERNAL_SERVER_ERROR
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result) shouldBe InternalError.asJson
      }

      "UpstreamErrorResponse 500 thrown" in new Test {
        val result: Future[Result] =
          handler.onServerError(requestHeader, UpstreamErrorResponse("test", 500, 500, Map("ACCEPT" -> List("application/vnd.hmrc.1.0+json"))))
        status(result).shouldBe(INTERNAL_SERVER_ERROR)
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result).shouldBe(InternalError.asJson)
      }
    }

    "return 504 with error body" when {
      "GatewayTimeoutException is thrown" in new Test {
        val result: Future[Result] = handler.onServerError(requestHeader, new GatewayTimeoutException("test") with NoStackTrace)
        status(result) shouldBe GATEWAY_TIMEOUT
        header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
        contentAsJson(result) shouldBe GatewayTimeoutError.asJson
      }

      Seq(499, GATEWAY_TIMEOUT).foreach { statusCode =>
        s"UpstreamErrorResponse $statusCode is thrown" in new Test {
          val result: Future[Result] =
            handler.onServerError(requestHeader, UpstreamErrorResponse("request timeout", statusCode, statusCode, Map.empty))
          status(result) shouldBe GATEWAY_TIMEOUT
          header("X-CorrelationId", result) shouldBe Some(generatedCorrelationId)
          contentAsJson(result) shouldBe GatewayTimeoutError.asJson
        }
      }
    }

    "return the request correlation ID and standard headers for an unhandled exception" in new Test {
      val result = handler.onServerError(requestHeader.addAttr(CorrelationIdKey, correlationId), new Exception("unexpected") with NoStackTrace)
      status(result) shouldBe INTERNAL_SERVER_ERROR
      contentAsJson(result) shouldBe InternalError.asJson
      header("X-CorrelationId", result) shouldBe Some(correlationId)
      header("X-Content-Type-Options", result) shouldBe Some("nosniff")
    }

    Seq(
      "not found"             -> new NotFoundException("test"),
      "authorisation failure" -> InsufficientEnrolments("test"),
      "JSON validation"       -> new JsValidationException("test", "test", classOf[String], "errs"),
      "gateway timeout"       -> new GatewayTimeoutException("test"),
      "upstream 4xx"          -> UpstreamErrorResponse("client error", TOO_MANY_REQUESTS, TOO_MANY_REQUESTS, Map.empty),
      "upstream 5xx"          -> UpstreamErrorResponse("server error", SERVICE_UNAVAILABLE, SERVICE_UNAVAILABLE, Map.empty),
      "upstream 499"          -> UpstreamErrorResponse("timeout", 499, 499, Map.empty),
      "upstream 504"          -> UpstreamErrorResponse("timeout", GATEWAY_TIMEOUT, GATEWAY_TIMEOUT, Map.empty)
    ).foreach { case (description, exception) =>
      s"return the request correlation ID and standard headers for $description" in new Test {
        val result = handler.onServerError(requestHeader.addAttr(CorrelationIdKey, correlationId), exception)
        header("X-CorrelationId", result) shouldBe Some(correlationId)
        header("X-Content-Type-Options", result) shouldBe Some("nosniff")
      }
    }

    "generate a correlation ID when the server error request has none" in new Test {
      val result = handler.onServerError(requestHeader, new Exception("unexpected") with NoStackTrace)
      header("X-CorrelationId", result).getOrElse(fail("Missing X-CorrelationId")) shouldBe generatedCorrelationId
      header("X-Content-Type-Options", result) shouldBe Some("nosniff")
    }
  }

  def anyVersionHeader: (String, String) = ACCEPT -> s"application/vnd.hmrc.1.0+json"

  private trait Test extends MockIdGenerator {
    val requestHeader: FakeRequest[AnyContent] = FakeRequest().withHeaders(anyVersionHeader)
    val correlationId: String                  = "a1e8057e-fbbc-47a8-a8b4-78d9f015c253"
    val generatedCorrelationId: String         = "test-correlation-id"
    private val auditConnector: AuditConnector = mock[AuditConnector]
    private val httpAuditEvent: HttpAuditEvent = mock[HttpAuditEvent]
    private val eventTags: Map[String, String] = Map("transactionName" -> "event.transactionName")

    private val dataEvent: DataEvent = DataEvent(
      auditSource = "auditSource",
      auditType = "event.auditType",
      eventId = "",
      tags = eventTags,
      detail = Map("test" -> "test"),
      generatedAt = Instant.now()
    )

    private val configuration: Configuration = Configuration(
      "appName"                                         -> "myApp",
      "bootstrap.errorHandler.warnOnly.statusCodes"     -> List(OK),
      "bootstrap.errorHandler.suppress4xxErrorMessages" -> false,
      "bootstrap.errorHandler.suppress5xxErrorMessages" -> false
    )

    val handler = new ErrorHandler(configuration, auditConnector, httpAuditEvent, mockIdGenerator)

    MockedIdGenerator.generateCorrelationId.returns(generatedCorrelationId).anyNumberOfTimes()

    (httpAuditEvent
      .dataEvent(_: String, _: String, _: RequestHeader, _: Map[String, String], _: TruncationLog)(_: HeaderCarrier))
      .expects(*, *, *, *, *, *)
      .returns(dataEvent)

    (auditConnector
      .sendEvent(_: DataEvent)(_: HeaderCarrier, _: ExecutionContext))
      .expects(*, *, *)
      .returns(Future.successful(Success))

  }

}
