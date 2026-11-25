package au.org.ala.userdetails.gorm

import au.org.ala.userdetails.IUserService
import au.org.ala.userdetails.MailchimpNewsletterService
import au.org.ala.userdetails.PasswordService
import au.org.ala.userdetails.ProfileService
import au.org.ala.userdetails.UserController
import au.org.ala.users.IUserProperty
import au.org.ala.ws.security.JwtProperties
import grails.testing.gorm.DataTest
import grails.testing.web.controllers.ControllerUnitTest
import org.grails.spring.beans.factory.InstanceFactoryBean

class UserControllerSpec extends UserDetailsSpec implements ControllerUnitTest<UserController>, DataTest {

    IUserService userService = Mock()
    PasswordService passwordService = Mock()
    ProfileService profileService = Mock()
    MailchimpNewsletterService mailchimpNewsletterService = Mock()

    void setupSpec() {
        mockDomains(User, Role, UserRole, UserProperty)
    }

    void setup() {
        defineBeans {
            userService(InstanceFactoryBean, userService, IUserService)
            jwtProperties(JwtProperties) {
                enabled = true
                fallbackToLegacyBehaviour = true
            }
        }
        controller.userService = userService
        controller.passwordService = passwordService
        controller.profileService = profileService
        controller.mailchimpNewsletterService = mailchimpNewsletterService
    }

    void 'shows the saved newsletter preference before account activation'() {
        given:
        def user = createUser(1)
        user.activated = false
        IUserProperty preference = Stub() {
            getValue() >> 'false'
        }

        when:
        Map result = controller.show('1')

        then:
        1 * userService.getUserById('1') >> user
        1 * passwordService.getResetPasswordUrl(user) >> 'reset-url'
        1 * userService.searchProperty(user, ProfileService.NEWSLETTER_OPT_IN) >> [preference]
        0 * mailchimpNewsletterService._
        result.newsletter == [available: true, subscribed: false, status: 'pending']
    }

    void 'updates the saved newsletter preference before account activation'() {
        given:
        def user = createUser(1)
        user.activated = false
        IUserProperty preference = Stub() {
            getValue() >> 'false'
        }
        request.method = 'POST'
        params.newsletterSubscribed = 'on'

        when:
        controller.update('1', null)

        then:
        2 * userService.getUserById('1') >> user
        1 * userService.adminUpdateUser('1', _, _) >> true
        1 * userService.searchProperty(user, ProfileService.NEWSLETTER_OPT_IN) >> [preference]
        1 * userService.addOrUpdateProperty(user, ProfileService.NEWSLETTER_OPT_IN, 'true') >> preference
        0 * mailchimpNewsletterService._
        0 * profileService._
        response.redirectedUrl == '/user/show/1'
    }

    void 'does not update newsletter when the admin control was not submitted'() {
        given:
        def user = createUser(1)
        request.method = 'POST'

        when:
        controller.update('1', null)

        then:
        2 * userService.getUserById('1') >> user
        1 * userService.adminUpdateUser('1', _, _) >> true
        0 * userService.searchProperty(_, _)
        0 * mailchimpNewsletterService._
        0 * profileService._
        response.redirectedUrl == '/user/show/1'
    }

    void 'applies an explicitly submitted preference when status is unavailable'() {
        given:
        def user = createUser(1)
        request.method = 'POST'
        params._newsletterSubscribed = ''

        when:
        controller.update('1', null)

        then:
        2 * userService.getUserById('1') >> user
        1 * userService.adminUpdateUser('1', _, _) >> true
        1 * mailchimpNewsletterService.getUserStatus(user) >>
                [available: false, subscribed: false, status: 'unavailable']
        1 * profileService.updateNewsletterSubscription(user, false) >> true
        response.redirectedUrl == '/user/show/1'
    }

    void 'removes the Mailchimp member after deleting a user'() {
        given:
        def user = createUser(1)
        request.method = 'POST'

        when:
        controller.delete('1')

        then:
        1 * userService.getUserById('1') >> user
        1 * userService.deleteUser(user)
        1 * mailchimpNewsletterService.removeMember(user.email) >> true
        response.redirectedUrl == '/user/list'
    }
}
