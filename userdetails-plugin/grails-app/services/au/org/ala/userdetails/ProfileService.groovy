/*
 * Copyright (C) 2022 Atlas of Living Australia
 * All Rights Reserved.
 *
 * The contents of this file are subject to the Mozilla Public
 * License Version 1.1 (the "License"); you may not use this file
 * except in compliance with the License. You may obtain a copy of
 * the License at http://www.mozilla.org/MPL/
 *
 * Software distributed under the License is distributed on an "AS
 * IS" basis, WITHOUT WARRANTY OF ANY KIND, either express or
 * implied. See the License for the specific language governing
 * rights and limitations under the License.
 */

package au.org.ala.userdetails

import au.org.ala.users.IUser
import au.org.ala.users.IUserProperty
import au.org.ala.users.UserRecord
import au.org.ala.ws.service.WebService
import grails.core.GrailsApplication
import org.apache.http.HttpStatus
import org.springframework.beans.factory.annotation.Autowired

class ProfileService {

    @Autowired
    IUserService userService
    WebService webService
    GrailsApplication grailsApplication
    def emailService

    List<? extends IUserProperty> getUserProperty(IUser user, String name) {
        userService.searchProperty(user, name)
    }

    IUserProperty saveUserProperty(IUser user, String name, String value) {
        userService.addOrUpdateProperty(user, name, value);
    }

    List<? extends IUserProperty> getAllAvailableProperties() {
        userService.searchProperty(null, null)
    }

    def createAlertForNewsBlogs(IUser user) {
        Map resp = webService.post("${grailsApplication.config.getProperty('alerts.url')}/api/alerts/user/createAlerts", [:],
                [userId: user.id, email: user.email, firstName: user.firstName, lastName: user.lastName])

        if (resp.statusCode == HttpStatus.SC_CREATED) {
            emailService.sendAccountActivationSuccess(user, resp.resp)
        } else if (resp.statusCode != HttpStatus.SC_OK) {
            log.error("Alerts returned ${resp} when trying to create user alerts for " + user.id + " with email: " + user.email)
        }
    }

    def unsubscribeAlertNewsBlogs(IUser user) {
        Map resp = webService.post("${grailsApplication.config.getProperty('alerts.url')}/api/alerts/user/${user.id}/unsubscribe", [:])
        if (resp.statusCode != HttpStatus.SC_OK) {
            log.error("Alerts returned ${resp} when trying to disable the user's alerts. " +
                    "The user has been disabled, but their alerts are still active.")
        }
    }

}
