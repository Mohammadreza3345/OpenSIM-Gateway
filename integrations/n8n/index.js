"use strict";

const { OpenSimGateway } = require("./nodes/OpenSimGateway/OpenSimGateway.node.js");
const { OpenSimGatewayApi } = require("./credentials/OpenSimGatewayApi.credentials.js");

module.exports = {
  nodes: [OpenSimGateway],
  credentials: [OpenSimGatewayApi],
};
