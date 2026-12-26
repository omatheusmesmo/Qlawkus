"""The prompt of the fact pass, without example facts."""
RULE = ("Do not return statements about whether a tool, login, service or build is currently working or authenticated: "
        "they describe one moment of one task, not the user.\n")
START = "Extract factual information and user preferences from this conversation.\n"
DESCRIBED = (START + "Return each fact as a separate line prefixed with '- ': one short sentence about the user, such "
                 "as who they are, the people in their life, what they do, like or avoid, and their plans and dates. Use "
                 "only what the conversation states. If it states no facts or preferences, return nothing.\n" + RULE
                 + "\nConversation:\n")
