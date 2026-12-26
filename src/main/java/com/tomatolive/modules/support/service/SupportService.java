package com.tomatolive.modules.support.service;

import com.tomatolive.modules.support.dto.SupportAskRequest;
import com.tomatolive.modules.support.dto.SupportAskResponse;

public interface SupportService {
    SupportAskResponse askSupport(SupportAskRequest request);
}