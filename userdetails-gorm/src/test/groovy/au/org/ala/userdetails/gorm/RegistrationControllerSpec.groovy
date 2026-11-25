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

package au.org.ala.userdetails.gorm

import au.org.ala.recaptcha.RecaptchaService
import au.org.ala.userdetails.EmailService
import au.org.ala.userdetails.IUserService
import au.org.ala.userdetails.MailchimpNewsletterService
import au.org.ala.userdetails.PasswordService
import au.org.ala.userdetails.ProfileService
import au.org.ala.userdetails.RegistrationController
import au.org.ala.users.IUser
import au.org.ala.users.IUserProperty
import au.org.ala.ws.security.JwtProperties
import grails.converters.JSON
import grails.testing.gorm.DataTest
import grails.testing.web.controllers.ControllerUnitTest
import org.grails.web.servlet.mvc.SynchronizerTokensHolder

import org.passay.RuleResult
import org.passay.RuleResultDetail

class RegistrationControllerSpec extends UserDetailsSpec implements ControllerUnitTest<RegistrationController>, DataTest {

    def passwordService = Mock(PasswordService)
    def userService = Mock(IUserService)
    def emailService = Mock(EmailService)
    def recaptchaService = Mock(RecaptchaService)
    def mailchimpNewsletterService = Stub(MailchimpNewsletterService) {
        getUserStatus(_) >> [available: true, subscribed: true, status: 'subscribed']
    }
    def profileService = Stub(ProfileService) {
        updateNewsletterSubscription(_, _ as Boolean) >> true
        migrateNewsletterSubscription(_, _ as Boolean, _) >> true
    }

    void setup() {
        defineBeans {
            jwtProperties(JwtProperties) {
                enabled = true
                fallbackToLegacyBehaviour = true
            }
        }
        controller.passwordService = passwordService
        controller.userService = userService
        controller.emailService = emailService
        controller.recaptchaService = recaptchaService
        controller.mailchimpNewsletterService = mailchimpNewsletterService
        controller.profileService = profileService
    }

    void setupSpec() {
        mockDomains(Role, User, Password, UserRole, UserProperty)
    }

    void "A new password must be supplied"() {
        setup:
        def authKey = UUID.randomUUID().toString()
        def user = createUser(1, authKey)
        def username = user.userName ?: user.email ?: ''

        when:
        params.userId = user.id
        params.password = ''
        params.reenteredPassword = ''
        params.authKey = authKey
        request.method = 'POST'
        controller.updatePassword()

        then:
        1 * userService.getUserById('1') >> user
        1 * passwordService.validatePassword(username, "") >> new RuleResult(
                false,
                new RuleResultDetail('TOO_SHORT', [minimumLength: 8, maximumLength: 64])
        )
        1 * passwordService.buildPasswordPolicy()
        0 * _ // no other interactions
        model.errors.getFieldError("password").codes.any { c -> c.contains('.blank.') }
        view == '/registration/passwordReset'
    }

    void "The new password must be at least the minimum required length"() {
        setup:
        def authKey = UUID.randomUUID().toString()
        def password = "12345"
        def user = createUser(1, authKey)

        when:
        params.userId = user.id
        params.password = password
        params.reenteredPassword = password
        params.authKey = authKey
        request.method = 'POST'
        controller.updatePassword()

        then:
        1 * userService.getUserById('1') >> user
        1 * passwordService.validatePassword(user.email, password) >> new RuleResult(
                false,
                new RuleResultDetail('TOO_SHORT', [minimumLength: 8, maximumLength: 64])
        )
        1 * passwordService.buildPasswordPolicy()
        0 * _ // no other interactions
        model.errors.getFieldError("password").codes.any { c -> c.contains('.too_short.') }
        view == '/registration/passwordReset'
    }

    void "Password is not updated when the re-entered password does not match"() {
        setup:
        def authKey = UUID.randomUUID().toString()
        def password = "123456789"
        def user = createUser(1, authKey)
        def reenteredPassword = "123456543"

        when:
        params.userId = user.id
        params.password = password
        params.reenteredPassword = reenteredPassword
        params.authKey = authKey
        request.method = 'POST'
        controller.updatePassword()

        then:
        1 * userService.getUserById('1') >> user
        1 * passwordService.validatePassword(user.email, password) >> new RuleResult(true)
        1 * passwordService.buildPasswordPolicy()
        0 * _ // no other interactions
        model.errors.getFieldError("reenteredPassword").codes.any { c -> c.contains('.validator.invalid') }
        model.passwordMatchFail
        view == '/registration/passwordReset'
    }

    void "Password is not updated when the password validation fails"() {
        setup:
        def authKey = UUID.randomUUID().toString()
        def password = "AKSdkffhMf"
        def user = createUser(1, authKey)
        def reenteredPassword = password

        when:
        params.userId = user.id
        params.password = password
        params.reenteredPassword = reenteredPassword
        params.authKey = authKey
        request.method = 'POST'
        controller.updatePassword()

        then:
        1 * userService.getUserById('1') >> user
        1 * passwordService.validatePassword(user.email, password) >> new RuleResult(
                false,
                new RuleResultDetail('INSUFFICIENT_CHARACTERISTICS', [successCount: '2', minimumRequired: '3', ruleCount: '4'])
        )
        1 * passwordService.buildPasswordPolicy()
        0 * _ // no other interactions
        model.errors.getFieldError("password").codes.any { c -> c.contains('.insufficient_characteristics') }
        model.passwordMatchFail
        view == '/registration/passwordReset'
    }

    void "Duplicate submits of the password form are directed to a page explaining what has happened"() {
        setup:
        def authKey = UUID.randomUUID().toString()
        def password = "password1"
        def user = createUser(1, authKey)

        when:
        params.userId = user.id
        params.password = password
        params.reenteredPassword = password
        params.authKey = authKey
        request.method = 'POST'
        // Note that duplicate submit error is the default behaviour.
        controller.updatePassword()

        then:
        1 * userService.getUserById('1') >> user
        1 * passwordService.validatePassword(user.email, password) >> new RuleResult(true)
        0 * _ // no other interactions
        !model.errors
        response.redirectedUrl == '/registration/duplicateSubmit'
    }

    void "A successful submission will result in the password being reset"() {
        setup:
        String authKey = "test"
        String password = "password1"
        IUser<Long> user = createUser(1, authKey)
        request.method = 'POST'
        params.userId = Long.toString(1)
        params.authKey = authKey
//        String authKey = UUID.randomUUID().toString()
//        String password = "password1"
//        User user = createUser(1, authKey)
//        def userId = Long.toString(1)?.toLong()

        // This is to allow the submitted token to pass validation.  Failure to do this will result in the invalidToken block being used.
        def tokenHolder = SynchronizerTokensHolder.store(session)

        params[SynchronizerTokensHolder.TOKEN_URI] = '/controller/handleForm'
        params[SynchronizerTokensHolder.TOKEN_KEY] = tokenHolder.generateToken(params[SynchronizerTokensHolder.TOKEN_URI])

        when:
        params.userId = 1
        params.password = password
        params.reenteredPassword = password
        params.authKey = authKey
        request.method = 'POST'
        // Note that duplicate submit error is the default behaviour.
        controller.updatePassword()

        then:
        1 * userService.getUserById('1') >> user
        1 * passwordService.resetPassword(user, password, _, _) >> true
        1 * passwordService.validatePassword(user.email, password) >> new RuleResult(true)
        1 * userService.clearTempAuthKey(user)
        0 * _ // no other interactions
        response.redirectedUrl == '/logout?url=%2Fregistration%2FpasswordResetSuccess'
    }

    def "Account is registered when a valid recaptcha Enterprise assessment is returned"() {
        setup:
        def password = 'password'
        def email = 'test@example.org'
        def authKey = '987'
        def recaptchaResponseKey = '123'
        def remoteAddressIp = '127.0.0.1'

        // This is to allow the submitted token to pass validation.  Failure to do this will result in the invalidToken block being used.
        def tokenHolder = SynchronizerTokensHolder.store(session)

        params[SynchronizerTokensHolder.TOKEN_URI] = '/controller/handleForm'
        params[SynchronizerTokensHolder.TOKEN_KEY] = tokenHolder.generateToken(params[SynchronizerTokensHolder.TOKEN_URI])

        when:
        params.email = email
        params.firstName = 'Test'
        params.lastName = 'Test'
        params['organisation'] = 'Org'
        params.country = 'AU'
        params.state = 'ACT'
        params.city = 'Canberra'
        params.password = password
        params.reenteredPassword = password
        params.newsletterOptIn = true
        params['g-recaptcha-response'] = recaptchaResponseKey
        request.remoteAddr = remoteAddressIp

        controller.register()

        then:
        1 * recaptchaService.verify(recaptchaResponseKey, 'register', remoteAddressIp, null) >> true
        1 * userService.isEmailInUse(email) >> false
        1 * passwordService.validatePassword(email, password) >> new RuleResult(true)
        1 * userService.registerUser(_) >> { def user = new User(); user.tempAuthKey = authKey; user }
        1 * userService.addOrUpdateProperty(_, 'newsletterOptIn', 'true')
        1 * passwordService.resetPassword(_, password, _, _)
        1 * userService.sendAccountActivation(_)
        0 * _ // no other interactions
        response.redirectedUrl == '/registration/accountCreated'
    }

    def "Account is registered when recaptcha is disabled"() {
        setup:
        def password = 'password'
        def email = 'test@example.org'
        def authKey = '987'
        def remoteAddressIp = '127.0.0.1'

        // This is to allow the submitted token to pass validation.  Failure to do this will result in the invalidToken block being used.
        def tokenHolder = SynchronizerTokensHolder.store(session)

        params[SynchronizerTokensHolder.TOKEN_URI] = '/controller/handleForm'
        params[SynchronizerTokensHolder.TOKEN_KEY] = tokenHolder.generateToken(params[SynchronizerTokensHolder.TOKEN_URI])

        when:
        params.email = email
        params.firstName = 'Test'
        params.lastName = 'Test'
        params['organisation'] = 'Org'
        params.country = 'AU'
        params.state = 'ACT'
        params.city = 'Canberra'
        params.password = password
        params.reenteredPassword = password
        request.remoteAddr = remoteAddressIp

        controller.register()

        then:
        1 * recaptchaService.verify(null, 'register', remoteAddressIp, null) >> true
        1 * userService.isEmailInUse(email) >> false
        1 * passwordService.validatePassword(email, password) >> new RuleResult(true)
        1 * userService.registerUser(_) >> { def user = new User(); user.tempAuthKey = authKey; user }
        1 * userService.addOrUpdateProperty(_, 'newsletterOptIn', 'false')
        1 * passwordService.resetPassword(_, password, _, _)
        1 * userService.sendAccountActivation(_)
        0 * _ // no other interactions
        response.redirectedUrl == '/registration/accountCreated'
    }

    def "Account is not registered when recaptcha Enterprise validation fails: #scenario"() {
        setup:
        // This is to allow the submitted token to pass validation.  Failure to do this will result in the invalidToken block being used.
        def tokenHolder = SynchronizerTokensHolder.store(session)

        params[SynchronizerTokensHolder.TOKEN_URI] = '/controller/handleForm'
        params[SynchronizerTokensHolder.TOKEN_KEY] = tokenHolder.generateToken(params[SynchronizerTokensHolder.TOKEN_URI])

        when:
        params.email = 'test@example.org'
        params.firstName = 'Test'
        params.lastName = 'Test'
        params['organisation'] = 'Org'
        params.country = 'AU'
        params.state = 'ACT'
        params.city = 'Canberra'
        params.password = 'password'
        params.reenteredPassword = 'password'
        params['g-recaptcha-response'] = recaptchaToken
        request.remoteAddr = '127.0.0.1'

        controller.register()

        then:
        1 * recaptchaService.verify(recaptchaToken, 'register', '127.0.0.1', null) >> false
        0 * userService.registerUser(_)
        0 * passwordService.resetPassword(_, _, _, _)
        0 * emailService.sendAccountActivation(_, _)
        1 * passwordService.buildPasswordPolicy()
        0 * _ // no other interactions
        view == '/registration/createAccount'
        !model.edit

        where:
        scenario              | recaptchaToken
        'missing token'       | null
        'rejected assessment' | 'token'
    }

    def "Account is not registered when password fails password policy"() {
        setup:
        def password = 'password'
        def email = 'test@example.org'
        def remoteAddressIp = '127.0.0.1'

        // This is to allow the submitted token to pass validation.  Failure to do this will result in the invalidToken block being used.
        def tokenHolder = SynchronizerTokensHolder.store(session)

        params[SynchronizerTokensHolder.TOKEN_URI] = '/controller/handleForm'
        params[SynchronizerTokensHolder.TOKEN_KEY] = tokenHolder.generateToken(params[SynchronizerTokensHolder.TOKEN_URI])

        when:
        params.email = email
        params.firstName = 'Test'
        params.lastName = 'Test'
        params['organisation'] = 'Org'
        params.country = 'AU'
        params.state = 'ACT'
        params.city = 'Canberra'
        params.password = password
        params.reenteredPassword = password
        request.remoteAddr = remoteAddressIp

        controller.register()

        then:
        1 * recaptchaService.verify(null, 'register', remoteAddressIp, null) >> true
        1 * userService.isEmailInUse(email) >> false
        1 * passwordService.validatePassword(email, password) >> new RuleResult(
                false,
                new RuleResultDetail('INSUFFICIENT_CHARACTERISTICS', [successCount: '2', minimumRequired: '3', ruleCount: '4'])
        )
        1 * passwordService.buildPasswordPolicy()
        0 * _ // no other interactions
        view == '/registration/createAccount'
        !model.edit
        flash.message.startsWith('The selected password does not meet the password policy.')
    }

    def "Account is updated when the current password is included"() {
        setup:
        def password = "HPVBq46QmEH0YhWo6xek"
        def authKey = "W0E6QMaKUJnzTlqSNQXk"
        IUser<Long> user = createUser(1, authKey)

        when:
        params.email = user.email
        params.firstName = 'Test'
        params.lastName = 'Test'
        params['organisation'] = 'Org'
        params.country = 'AU'
        params.state = 'ACT'
        params.city = 'Canberra'
        params.confirmUserPassword = password
        request.remoteAddr = '127.0.0.1'

        controller.update()

        then:
        1 * userService.currentUser >> user
        1 * passwordService.checkUserPassword(user, password) >> true
        1 * userService.updateUser(user.userId, params, _) >> true
        1 * userService.getUserById(user.userId) >> user
        0 * _ // no other interactions
        response.redirectedUrl == '/profile'
    }

    def "Account is not updated when wrong password is specified"() {
        setup:
        def wrongPassword = 'O6I8NdjRFLXpwOVhYeWt'
        def authKey = "W0E6QMaKUJnzTlqSNQXk"
        IUser<Long> user = createUser(1, authKey)

        when:
        params.email = 'test@example.org'
        params.firstName = 'Test'
        params.lastName = 'Test'
        params['organisation'] = 'Org'
        params.country = 'AU'
        params.state = 'ACT'
        params.city = 'Canberra'
        params.confirmUserPassword = wrongPassword
        request.remoteAddr = '127.0.0.1'

        controller.update()

        then:
        1 * userService.currentUser >> user
        1 * userService.isEmailInUse('test@example.org')
        1 * passwordService.checkUserPassword(user, wrongPassword) >> false
        1 * passwordService.buildPasswordPolicy()
        0 * _ // no other interactions
        flash.message == 'Incorrect password. Could not update account details. Please try again.'
        model.edit
        model.user == user
        view == '/registration/createAccount'
    }

    def "Account is not updated when the user cannot be found"() {
        setup:
        def password = 'HPVBq46QmEH0YhWo6xek'

        when:
        params.email = 'test@example.org'
        params.firstName = 'Test'
        params.lastName = 'Test'
        params['organisation'] = 'Org'
        params.country = 'AU'
        params.state = 'ACT'
        params.city = 'Canberra'
        params.confirmUserPassword = password
        request.remoteAddr = '127.0.0.1'

        controller.update()

        then:
        1 * userService.currentUser >> null
        0 * _ // no other interactions
        model.msg == "The current user details could not be found"
        view == '/registration/accountError'
    }

    def "Account is not updated when the user details cannot be updated"() {
        setup:
        def password = 'HPVBq46QmEH0YhWo6xek'
        def authKey = "W0E6QMaKUJnzTlqSNQXk"
        IUser<Long> user = createUser(1, authKey)

        when:
        params.email = 'test@example.org'
        params.firstName = 'Test'
        params.lastName = 'Test'
        params['organisation'] = 'Org'
        params.country = 'AU'
        params.state = 'ACT'
        params.city = 'Canberra'
        params.confirmUserPassword = password
        request.remoteAddr = '127.0.0.1'

        controller.update()

        then:
        1 * userService.currentUser >> user
        1 * userService.isEmailInUse('test@example.org')
        1 * passwordService.checkUserPassword(user, password) >> true
        1 * userService.updateUser(user.userId, params, _) >> false
        0 * _ // no other interactions
        model.msg == "Failed to update user profile - unknown error"
        view == '/registration/accountError'
    }

    void "A new email address must not be in use by others"() {
        setup:
        User currentUser = new User()
        currentUser.email = 'currentUser@example.org'
        userService.currentUser >> currentUser
        params.email = 'in.use@example.org'

        when:
        controller.update()

        then:
        1 * userService.isEmailInUse(params.email) >> true
        def jsonMap = JSON.parse(response.getContentAsString())
        jsonMap.success == false
        jsonMap.error == "Failed to update email - A user is already registered with the email address."
    }

    void "Account is updated when a valid new email address is supplied"() {
        setup:
        User currentUser = new User()
        currentUser.email = 'currentUser@example.org'
        userService.currentUser >> currentUser

        params.email = 'test@example.org'
        params.firstName = 'Test'
        params.lastName = 'Test'
        params['organisation'] = 'Org'
        params.country = 'AU'
        params.state = 'ACT'
        params.city = 'Canberra'
        params.password = 'password'
        params.confirmUserPassword = 'password'

        when:
        controller.update()

        then:
        1 * passwordService.checkUserPassword(currentUser, 'password') >> true
        1 * userService.updateUser(_, _, _) >> true
        1 * userService.getUserById(_) >> currentUser
        1 * userService.isEmailInUse(params.email) >> false
        //when email is changed, cannot access my profile until user activate the account
        def jsonMap = JSON.parse(response.getContentAsString())
        jsonMap.success == true
    }

    void "Activation removes the temporary newsletter property after Mailchimp is updated"() {
        given:
        IUser<Long> user = createUser(1)
        IUserProperty newsletterPreference = Stub() {
            getValue() >> 'true'
        }
        ProfileService activationProfileService = Mock()
        controller.profileService = activationProfileService
        params.userId = '1'

        when:
        controller.activateAccount()

        then:
        1 * userService.getUserById('1') >> user
        1 * userService.activateAccount(user, _) >> true
        1 * activationProfileService.createAlertForNewsBlogs(user)
        1 * userService.searchProperty(user, ProfileService.NEWSLETTER_OPT_IN) >> [newsletterPreference]
        1 * userService.searchProperty(user, ProfileService.NEWSLETTER_PREVIOUS_EMAIL) >> []
        1 * activationProfileService.migrateNewsletterSubscription(user, true, null) >> true
        1 * userService.removeUserProperty(user, [ProfileService.NEWSLETTER_OPT_IN,
                                                   ProfileService.NEWSLETTER_PREVIOUS_EMAIL])
        view == '/registration/accountActivatedSuccessful'
    }

    void "Repeated activation does not change Mailchimp without a pending preference"() {
        given:
        IUser<Long> user = createUser(1)
        ProfileService activationProfileService = Mock()
        controller.profileService = activationProfileService
        params.userId = '1'

        when:
        controller.activateAccount()

        then:
        1 * userService.getUserById('1') >> user
        1 * userService.activateAccount(user, _) >> true
        1 * activationProfileService.createAlertForNewsBlogs(user)
        1 * userService.searchProperty(user, ProfileService.NEWSLETTER_OPT_IN) >> []
        0 * activationProfileService.migrateNewsletterSubscription(_, _, _)
        0 * userService.removeUserProperty(_, _)
        view == '/registration/accountActivatedSuccessful'
    }

}
