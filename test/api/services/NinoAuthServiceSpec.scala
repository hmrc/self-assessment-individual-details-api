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

package api.services

import api.config.{ConfidenceLevelConfig, MockAppConfig}
import api.connectors.CheckAgentClientRelationshipConnector
import api.models.errors.*
import org.scalamock.handlers.CallHandler
import play.api.http.Status.{INTERNAL_SERVER_ERROR, NOT_FOUND, OK}
import uk.gov.hmrc.auth.core.{AffinityGroup, AuthConnector, ConfidenceLevel, Enrolment, EnrolmentIdentifier, Enrolments, InsufficientEnrolments}
import uk.gov.hmrc.auth.core.AffinityGroup.{Agent, Individual, Organisation}
import uk.gov.hmrc.auth.core.authorise.Predicate
import uk.gov.hmrc.auth.core.retrieve.{Retrieval, ~}
import uk.gov.hmrc.auth.core.retrieve.v2.Retrievals.{affinityGroup, authorisedEnrolments, nino}
import uk.gov.hmrc.http.HttpResponse
import uk.gov.hmrc.http.HeaderCarrier

import scala.concurrent.{ExecutionContext, Future}

class NinoAuthServiceSpec extends ServiceSpec with MockAppConfig {

  private val userNino: String = "AA123456A"
  private val arn: String      = "TARN1234567"

  private val retrieval: Retrieval[Option[AffinityGroup] ~ Enrolments ~ Option[String]] =
    affinityGroup and authorisedEnrolments and nino

  private def individualWithNino(value: String): ~[~[Option[AffinityGroup], Enrolments], Option[String]] =
    new ~(new ~(Some(Individual), Enrolments(Set.empty)), Some(value))

  private val individualWithoutNino: ~[~[Option[AffinityGroup], Enrolments], Option[String]] =
    new ~(new ~(Some(Individual), Enrolments(Set.empty)), None)

  private def organisationWithNino(value: String): ~[~[Option[AffinityGroup], Enrolments], Option[String]] =
    new ~(new ~(Some(Organisation), Enrolments(Set.empty)), Some(value))

  private val organisationWithoutNino: ~[~[Option[AffinityGroup], Enrolments], Option[String]] =
    new ~(new ~(Some(Organisation), Enrolments(Set.empty)), None)

  private def agentWithArn(value: String): ~[~[Option[AffinityGroup], Enrolments], Option[String]] =
    new ~(
      new ~(
        Some(Agent),
        Enrolments(Set(Enrolment("HMRC-AS-AGENT", List(EnrolmentIdentifier("AgentReferenceNumber", value)), "Active")))
      ),
      None
    )

  private val agentWithoutArn: ~[~[Option[AffinityGroup], Enrolments], Option[String]] =
    new ~(new ~(Some(Agent), Enrolments(Set(Enrolment("HMRC-AS-AGENT", Nil, "Active")))), None)

  private val noAffinityGroup: ~[~[Option[AffinityGroup], Enrolments], Option[String]] =
    new ~(new ~(None, Enrolments(Set.empty)), None)

  "calling .checkAuthorisedNino" when {
    Seq(true, false).foreach { authValidationEnabled =>
      s"authValidationEnabled is $authValidationEnabled" when {
        "the user is an individual" should {
          "return ClientNotEnrolledError when the authenticated NINO matches the user provided one" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(individualWithNino(userNino)))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientNotEnrolledError
          }

          "return ClientOrAgentNotAuthorisedError when the authenticated NINO does not match the user provided one" in new Test(
            authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(individualWithNino("BB123456B")))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientOrAgentNotAuthorisedError
          }

          "return ClientOrAgentNotAuthorisedError when the individual has no NINO" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(individualWithoutNino))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientOrAgentNotAuthorisedError
          }
        }

        "the user is an organisation" should {
          "return ClientNotEnrolledError when the authenticated NINO matches the user provided one" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(organisationWithNino(userNino)))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientNotEnrolledError
          }

          "return ClientOrAgentNotAuthorisedError when the authenticated NINO does not match the user provided one" in new Test(
            authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(organisationWithNino("BB123456B")))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientOrAgentNotAuthorisedError
          }

          "return ClientOrAgentNotAuthorisedError when the organisation has no NINO" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(organisationWithoutNino))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientOrAgentNotAuthorisedError
          }
        }

        "the user is an agent" should {
          "return ClientNotEnrolledError when the agent has an active relationship with the client" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(agentWithArn(arn)))
            MockedAgentClientRelationshipConnector
              .getAgentClientRelationship(arn, userNino)
              .returns(Future.successful(HttpResponse(OK, "")))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientNotEnrolledError
          }

          "return ClientOrAgentNotAuthorisedError when no relationship exists" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(agentWithArn(arn)))
            MockedAgentClientRelationshipConnector
              .getAgentClientRelationship(arn, userNino)
              .returns(Future.successful(HttpResponse(NOT_FOUND, "")))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientOrAgentNotAuthorisedError
          }

          "return InternalError when the relationship service returns another status" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(agentWithArn(arn)))
            MockedAgentClientRelationshipConnector
              .getAgentClientRelationship(arn, userNino)
              .returns(Future.successful(HttpResponse(INTERNAL_SERVER_ERROR, "")))

            await(target.checkAuthorisedNino(userNino)) shouldBe InternalError
          }

          "return ClientOrAgentNotAuthorisedError when the agent enrolment has no ARN" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(agentWithoutArn))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientOrAgentNotAuthorisedError
          }
        }

        "the user has an invalid affinity group" should {
          "return ClientOrAgentNotAuthorisedError" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(noAffinityGroup))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientOrAgentNotAuthorisedError
          }
        }

        "authorisation fails" should {
          "return ClientOrAgentNotAuthorisedError for an authorisation exception" in new Test(authValidationEnabled) {
            MockedAuthConnector
              .authorised(retrieval)
              .returns(Future.failed(InsufficientEnrolments()))

            await(target.checkAuthorisedNino(userNino)) shouldBe ClientOrAgentNotAuthorisedError
          }

          "return InternalError for an unexpected error" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.failed(new RuntimeException("unexpected")))

            await(target.checkAuthorisedNino(userNino)) shouldBe InternalError
          }
        }

        "the relationship service fails" should {
          "return InternalError" in new Test(authValidationEnabled) {
            MockedAuthConnector.authorised(retrieval).returns(Future.successful(agentWithArn(arn)))
            MockedAgentClientRelationshipConnector
              .getAgentClientRelationship(arn, userNino)
              .returns(Future.failed(new RuntimeException("unexpected")))

            await(target.checkAuthorisedNino(userNino)) shouldBe InternalError
          }
        }
      }
    }
  }

  private class Test(authValidationEnabled: Boolean) {
    private val mockAuthConnector: AuthConnector = mock[AuthConnector]

    private val mockAgentClientRelationshipConnector: CheckAgentClientRelationshipConnector =
      mock[CheckAgentClientRelationshipConnector]

    private val expectedPredicate: Predicate = EnrolmentsAuthService.additionalNinoAuthorisationPredicate(
      authValidationEnabled = authValidationEnabled
    )

    MockedAppConfig.confidenceLevelConfig.returns(
      ConfidenceLevelConfig(
        confidenceLevel = ConfidenceLevel.L250,
        definitionEnabled = true,
        authValidationEnabled = authValidationEnabled
      )
    )

    lazy val target: NinoAuthService = new NinoAuthService(
      mockAuthConnector,
      mockAgentClientRelationshipConnector,
      mockAppConfig
    )

    object MockedAuthConnector {

      def authorised[A](retrieval: Retrieval[A]): CallHandler[Future[A]] =
        (mockAuthConnector
          .authorise[A](_: Predicate, _: Retrieval[A])(_: HeaderCarrier, _: ExecutionContext))
          .expects(expectedPredicate, retrieval, *, *)

    }

    object MockedAgentClientRelationshipConnector {

      def getAgentClientRelationship(agentReferenceNumber: String, nino: String): CallHandler[Future[HttpResponse]] =
        (mockAgentClientRelationshipConnector
          .getAgentClientRelationship(_: String, _: String)(_: HeaderCarrier, _: ExecutionContext))
          .expects(agentReferenceNumber, nino, *, *)

    }

  }

}
