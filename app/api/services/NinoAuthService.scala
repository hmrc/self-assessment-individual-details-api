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

import api.config.AppConfig
import api.connectors.CheckAgentClientRelationshipConnector
import api.models.errors.*
import api.utils.Logging
import play.api.http.Status.{NOT_FOUND, OK}
import uk.gov.hmrc.auth.core.AffinityGroup.{Agent, Individual, Organisation}
import uk.gov.hmrc.auth.core.{AuthConnector, AuthorisationException, AuthorisedFunctions, Enrolments}
import uk.gov.hmrc.auth.core.retrieve.v2.Retrievals.{affinityGroup, authorisedEnrolments, nino}
import uk.gov.hmrc.auth.core.retrieve.~
import uk.gov.hmrc.http.HeaderCarrier

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class NinoAuthService @Inject() (val authConnector: AuthConnector, connector: CheckAgentClientRelationshipConnector, appConfig: AppConfig)
    extends AuthorisedFunctions
    with Logging {

  private lazy val authorisationEnabled: Boolean = appConfig.confidenceLevelConfig.authValidationEnabled

  def checkAuthorisedNino(userNino: String)(implicit hc: HeaderCarrier, ec: ExecutionContext): Future[MtdError] =
    authorised(EnrolmentsAuthService.additionalNinoAuthorisationPredicate(authorisationEnabled))
      .retrieve(affinityGroup and authorisedEnrolments and nino) {
        case Some(Individual | Organisation) ~ _ ~ maybeAuthNino =>
          if (maybeAuthNino.contains(userNino)) {
            Future.successful(ClientNotEnrolledError)
          } else {
            Future.successful(ClientOrAgentNotAuthorisedError)
          }
        case Some(Agent) ~ enrolments ~ _ =>
          determineAgentClientRelationship(enrolments, userNino)
        case _ ~ _ ~ _ =>
          logger.warn(s"[NinoAuthService][checkAuthorisedNino] Invalid AffinityGroup.")
          Future.successful(ClientOrAgentNotAuthorisedError)
      }
      .recoverWith {
        case _: AuthorisationException =>
          Future.successful(ClientOrAgentNotAuthorisedError)
        case error =>
          logger.warn(s"[NinoAuthService][checkAuthorisedNino] An unexpected error occurred: $error")
          Future.successful(InternalError)
      }

  private def determineAgentClientRelationship(enrolments: Enrolments, userNino: String)(implicit
      hc: HeaderCarrier,
      ec: ExecutionContext): Future[MtdError] = {
    EnrolmentsAuthService.extractArn(enrolments) match {
      case Some(arn) =>
        connector.getAgentClientRelationship(arn, userNino).map {
          _.status match {
            case OK        => ClientNotEnrolledError
            case NOT_FOUND => ClientOrAgentNotAuthorisedError
            case status =>
              logger.warn(s"[NinoAuthService][determineAgentClientRelationship] Unexpected status code from agent-client-relationships: $status")
              InternalError
          }
        }
      case None =>
        logger.warn("[NinoAuthService][determineAgentClientRelationship] No AgentReferenceNumber defined on agent enrolment.")
        Future.successful(ClientOrAgentNotAuthorisedError)

    }
  }

}
