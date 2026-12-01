workspace "Hierarchical identifiers" {
    !identifiers hierarchical
    model {
        orders = softwareSystem "Orders" {
            api = container "Orders API"
            adapter = container "Orders adapter"
        }
        billing = softwareSystem "Billing" {
            !include hierarchical-billing.dsl
        }
        billing.api -> orders.api "Calls"
    }
    views {
        dynamic * "Flow" {
            billing.api -> orders.api "Calls"
        }
    }
}
