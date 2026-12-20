from homeassistant import config_entries

class KidsPhoneFlow(config_entries.ConfigFlow, domain="kids_phone"):
    VERSION = 1

    async def async_step_user(self, user_input=None):
        await self.async_set_unique_id("household")
        self._abort_if_unique_id_configured()
        if user_input is not None:
            return self.async_create_entry(title="Kids Phone", data={})
        return self.async_show_form(step_id="user")
